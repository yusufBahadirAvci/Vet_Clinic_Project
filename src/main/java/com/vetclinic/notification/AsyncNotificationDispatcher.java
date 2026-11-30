package com.vetclinic.notification;

import com.vetclinic.common.LogMasker;
import com.vetclinic.user.domain.User;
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
    private final TaskExecutor emailExecutor;
    private final TaskExecutor smsExecutor;

    /** E-mail and SMS use separate executors: a stuck mail server must never delay an SMS. */
    public AsyncNotificationDispatcher(NotificationService notificationService,
                                       @Qualifier("emailNotificationExecutor") TaskExecutor emailExecutor,
                                       @Qualifier("smsNotificationExecutor") TaskExecutor smsExecutor) {
        this.notificationService = notificationService;
        this.emailExecutor = emailExecutor;
        this.smsExecutor = smsExecutor;
    }

    /** @param normalizedContact an e-mail or phone number already normalized by ContactNormalizer */
    public void notifyContactAfterCommit(String normalizedContact, String subject, String body) {
        boolean email = normalizedContact.indexOf('@') >= 0;
        dispatchAfterCommit(email, mask(normalizedContact),
                () -> notificationService.notifyContact(normalizedContact, subject, body), null);
    }

    /** Same as {@link #notifyUserAfterCommit(User, String, String, Runnable)} without a failure callback. */
    public void notifyUserAfterCommit(User user, String subject, String body) {
        notifyUserAfterCommit(user, subject, body, null);
    }

    /**
     * Queues {@link NotificationService#notifyUser} (e-mail if the user has one, otherwise SMS).
     *
     * @param onFailure run if the message could not be sent (the send threw, or the queue was full); may be null.
     *                  It runs on the sending thread, or on the caller's thread when the queue is full.
     *                  It must not throw.
     */
    public void notifyUserAfterCommit(User user, String subject, String body, Runnable onFailure) {
        boolean email = hasText(user.getEmail());
        String masked = email ? LogMasker.maskEmail(user.getEmail()) : LogMasker.maskPhone(user.getPhone());
        dispatchAfterCommit(email, masked, () -> notificationService.notifyUser(user, subject, body), onFailure);
    }

    private void dispatchAfterCommit(boolean email, String masked, Runnable send, Runnable onFailure) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(email, masked, send, onFailure);
                }
            });
        } else {
            submit(email, masked, send, onFailure);
        }
    }

    private void submit(boolean email, String masked, Runnable send, Runnable onFailure) {
        try {
            TaskExecutor executor = email ? emailExecutor : smsExecutor;
            executor.execute(() -> run(masked, send, onFailure));
        } catch (RejectedExecutionException e) {
            log.warn("Notification queue is full, message for {} was dropped", masked);
            failed(masked, onFailure);
        }
    }

    private void run(String masked, Runnable send, Runnable onFailure) {
        try {
            send.run();
        } catch (RuntimeException e) {
            log.warn("Could not send a notification to {} ({})", masked, e.getClass().getSimpleName());
            failed(masked, onFailure);
        }
    }

    private void failed(String masked, Runnable onFailure) {
        if (onFailure == null) {
            return;
        }
        try {
            onFailure.run();
        } catch (RuntimeException e) {
            log.warn("Failure handler for the notification to {} also failed ({})", masked,
                    e.getClass().getSimpleName());
        }
    }

    private static String mask(String contact) {
        return contact.indexOf('@') >= 0 ? LogMasker.maskEmail(contact) : LogMasker.maskPhone(contact);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
