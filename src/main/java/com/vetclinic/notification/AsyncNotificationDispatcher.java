package com.vetclinic.notification;

import com.vetclinic.common.LogMasker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.RejectedExecutionException;

/**
 * Sends a notification on a background thread, after the surrounding transaction has committed, so the web
 * response never waits for SMTP and a failed send cannot change the response or roll anything back.
 * The actual sending still goes through {@link NotificationService} (CLAUDE.md rule 8).
 * A failure is logged with the masked contact and the exception class only: exception messages from mail
 * libraries list the recipient addresses.
 */
@Component
public class AsyncNotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(AsyncNotificationDispatcher.class);

    private final NotificationService notificationService;
    private final TaskExecutor notificationExecutor;

    public AsyncNotificationDispatcher(NotificationService notificationService,
                                       @Qualifier("notificationExecutor") TaskExecutor notificationExecutor) {
        this.notificationService = notificationService;
        this.notificationExecutor = notificationExecutor;
    }

    /** @param normalizedContact an e-mail or phone number already normalized by ContactNormalizer */
    public void notifyContactAfterCommit(String normalizedContact, String subject, String body) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(normalizedContact, subject, body);
                }
            });
        } else {
            submit(normalizedContact, subject, body);
        }
    }

    private void submit(String contact, String subject, String body) {
        try {
            notificationExecutor.execute(() -> send(contact, subject, body));
        } catch (RejectedExecutionException e) {
            log.warn("Notification queue is full, message for {} was dropped", mask(contact));
        }
    }

    private void send(String contact, String subject, String body) {
        try {
            notificationService.notifyContact(contact, subject, body);
        } catch (RuntimeException e) {
            log.warn("Could not send a notification to {} ({})", mask(contact), e.getClass().getSimpleName());
        }
    }

    private static String mask(String contact) {
        return contact.indexOf('@') >= 0 ? LogMasker.maskEmail(contact) : LogMasker.maskPhone(contact);
    }
}
