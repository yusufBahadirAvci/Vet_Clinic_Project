package com.vetclinic.notification;

import com.vetclinic.user.domain.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(OutputCaptureExtension.class)
class AsyncNotificationDispatcherTest {

    private final NotificationService notificationService = mock(NotificationService.class);
    private final List<Runnable> queue = new ArrayList<>();
    private final List<Runnable> emailQueue = new ArrayList<>();
    private final AsyncNotificationDispatcher dispatcher =
            new AsyncNotificationDispatcher(notificationService, emailQueue::add, queue::add);

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void theCallerOnlyQueuesTheMessage() {
        dispatcher.notifyContactAfterCommit("+905321234567", "Subject", "Body");

        verifyNoInteractions(notificationService);
        assertThat(queue).hasSize(1);
        queue.get(0).run();
        verify(notificationService).notifyContact("+905321234567", "Subject", "Body");
    }

    @Test
    void emailAndSmsGoToSeparateQueues() {
        dispatcher.notifyContactAfterCommit("ayse@example.com", "Subject", "Body");
        assertThat(emailQueue).hasSize(1);
        assertThat(queue).isEmpty();

        dispatcher.notifyContactAfterCommit("+905321234567", "Subject", "Body");
        assertThat(emailQueue).hasSize(1);
        assertThat(queue).hasSize(1);
    }

    @Test
    void insideATransactionNothingIsQueuedUntilTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.notifyContactAfterCommit("+905321234567", "Subject", "Body");
        assertThat(queue).isEmpty();

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(queue).hasSize(1);
    }

    @Test
    void aRolledBackTransactionSendsNothing() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.notifyContactAfterCommit("+905321234567", "Subject", "Body");
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        assertThat(queue).isEmpty();
    }

    @Test
    void aFailedSendIsSwallowedAndLoggedWithoutTheAddressOrTheMessage(CapturedOutput output) {
        doThrow(new IllegalStateException("could not send to ayse@example.com"))
                .when(notificationService).notifyContact(any(), any(), any());
        dispatcher.notifyContactAfterCommit("ayse@example.com", "Subject", "Body");

        assertThatCode(() -> emailQueue.get(0).run()).doesNotThrowAnyException();

        assertThat(output.getAll()).contains("a***@example.com").contains("IllegalStateException");
        assertThat(output.getAll()).doesNotContain("ayse@example.com").doesNotContain("could not send");
    }

    @Test
    void aFullQueueDoesNotBreakTheCaller(CapturedOutput output) {
        AsyncNotificationDispatcher full = new AsyncNotificationDispatcher(notificationService, queue::add, task -> {
            throw new RejectedExecutionException("queue full");
        });

        assertThatCode(() -> full.notifyContactAfterCommit("+905321234567", "Subject", "Body"))
                .doesNotThrowAnyException();

        assertThat(output.getAll()).contains("+90532*****67").doesNotContain("+905321234567");
    }

    @Test
    void aUserWithAnEmailGoesToTheEmailQueueAndIsSentWithNotifyUser() {
        User user = user("ayse@example.com", "+905321234567");

        dispatcher.notifyUserAfterCommit(user, "Subject", "Body");

        verifyNoInteractions(notificationService);
        assertThat(emailQueue).hasSize(1);
        assertThat(queue).isEmpty();
        emailQueue.get(0).run();
        verify(notificationService).notifyUser(user, "Subject", "Body");
    }

    @Test
    void aUserWithOnlyAPhoneGoesToTheSmsQueue() {
        dispatcher.notifyUserAfterCommit(user(null, "+905321234567"), "Subject", "Body");

        assertThat(queue).hasSize(1);
        assertThat(emailQueue).isEmpty();
    }

    @Test
    void aUserMessageIsQueuedOnlyAfterTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        dispatcher.notifyUserAfterCommit(user("ayse@example.com", null), "Subject", "Body");
        assertThat(emailQueue).isEmpty();

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(emailQueue).hasSize(1);
    }

    @Test
    void aFailedUserSendIsLoggedMaskedAndTheFailureCallbackRuns(CapturedOutput output) {
        doThrow(new IllegalStateException("could not send to ayse@example.com"))
                .when(notificationService).notifyUser(any(), any(), any());
        AtomicInteger failures = new AtomicInteger();
        dispatcher.notifyUserAfterCommit(user("ayse@example.com", null), "Subject", "Body", failures::incrementAndGet);

        assertThatCode(() -> emailQueue.get(0).run()).doesNotThrowAnyException();

        assertThat(failures).hasValue(1);
        assertThat(output.getAll()).contains("a***@example.com").contains("IllegalStateException");
        assertThat(output.getAll()).doesNotContain("ayse@example.com").doesNotContain("could not send");
    }

    @Test
    void aSuccessfulUserSendDoesNotRunTheFailureCallback() {
        AtomicInteger failures = new AtomicInteger();
        dispatcher.notifyUserAfterCommit(user("ayse@example.com", null), "Subject", "Body", failures::incrementAndGet);

        emailQueue.get(0).run();

        assertThat(failures).hasValue(0);
    }

    @Test
    void aFullQueueRunsTheFailureCallbackAndDoesNotBreakTheCaller() {
        AsyncNotificationDispatcher full = new AsyncNotificationDispatcher(notificationService, task -> {
            throw new RejectedExecutionException("queue full");
        }, queue::add);
        AtomicInteger failures = new AtomicInteger();

        assertThatCode(() -> full.notifyUserAfterCommit(user("ayse@example.com", null), "Subject", "Body",
                failures::incrementAndGet)).doesNotThrowAnyException();

        assertThat(failures).hasValue(1);
    }

    @Test
    void aFailingFailureCallbackIsSwallowed() {
        doThrow(new IllegalStateException("boom")).when(notificationService).notifyUser(any(), any(), any());
        dispatcher.notifyUserAfterCommit(user("ayse@example.com", null), "Subject", "Body", () -> {
            throw new IllegalStateException("callback boom");
        });

        assertThatCode(() -> emailQueue.get(0).run()).doesNotThrowAnyException();
    }

    private static User user(String email, String phone) {
        User user = new User();
        user.setEmail(email);
        user.setPhone(phone);
        return user;
    }
}
