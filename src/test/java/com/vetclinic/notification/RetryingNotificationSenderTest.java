package com.vetclinic.notification;

import com.vetclinic.notification.domain.Channel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class RetryingNotificationSenderTest {

    private static final String ADDRESS = "ayse.demir@example.com";

    private final NotificationSender delegate = mock(NotificationSender.class);
    private final List<Duration> waits = new ArrayList<>();
    private final RetryingNotificationSender.Sleeper fakeSleeper = waits::add;

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    private RetryingNotificationSender sender(int maxAttempts) {
        when(delegate.channel()).thenReturn(Channel.EMAIL);
        return new RetryingNotificationSender(delegate, maxAttempts, Duration.ofSeconds(1), 2, fakeSleeper);
    }

    @Test
    void usesTheChannelOfTheWrappedSender() {
        assertThat(sender(3).channel()).isEqualTo(Channel.EMAIL);
    }

    @Test
    void sendsOnceWhenTheFirstTryWorks() {
        sender(3).send(ADDRESS, "Your code", "Code");

        verify(delegate, times(1)).send(ADDRESS, "Your code", "Code");
        assertThat(waits).isEmpty();
    }

    @Test
    void triesAgainWithGrowingWaitsUntilTheSendWorks() {
        doThrow(new IllegalStateException("down")).doThrow(new IllegalStateException("down")).doNothing()
                .when(delegate).send(ADDRESS, "Your code", "Code");

        sender(3).send(ADDRESS, "Your code", "Code");

        verify(delegate, times(3)).send(ADDRESS, "Your code", "Code");
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    @Test
    void givesUpAfterTheLastTryAndThrowsTheLastError() {
        IllegalStateException last = new IllegalStateException("still down");
        doThrow(new IllegalStateException("down")).doThrow(new IllegalStateException("down")).doThrow(last)
                .when(delegate).send(ADDRESS, "Your code", "Code");

        assertThatThrownBy(() -> sender(3).send(ADDRESS, "Your code", "Code")).isSameAs(last);

        verify(delegate, times(3)).send(ADDRESS, "Your code", "Code");
        assertThat(waits).hasSize(2);
    }

    @Test
    void oneAttemptMeansNoRetry() {
        doThrow(new IllegalStateException("down")).when(delegate).send(ADDRESS, "Your code", "Code");

        assertThatThrownBy(() -> sender(1).send(ADDRESS, "Your code", "Code"))
                .isInstanceOf(IllegalStateException.class);

        verify(delegate, times(1)).send(ADDRESS, "Your code", "Code");
        assertThat(waits).isEmpty();
    }

    @Test
    void stopsTryingWhenTheThreadIsInterrupted() {
        IllegalStateException first = new IllegalStateException("down");
        doThrow(first).when(delegate).send(ADDRESS, "Your code", "Code");
        when(delegate.channel()).thenReturn(Channel.EMAIL);
        RetryingNotificationSender sender = new RetryingNotificationSender(delegate, 3, Duration.ofSeconds(1), 2,
                duration -> {
                    throw new InterruptedException();
                });

        assertThatThrownBy(() -> sender.send(ADDRESS, "Your code", "Code")).isSameAs(first);

        verify(delegate, times(1)).send(ADDRESS, "Your code", "Code");
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void logsOnlyTheMaskedAddress(CapturedOutput output) {
        doThrow(new IllegalStateException("down")).doNothing().when(delegate).send(ADDRESS, "Your code", "Code");

        sender(3).send(ADDRESS, "Your code", "Code");

        assertThat(output).contains("Attempt 1 of 3").contains("a*********@example.com")
                .contains("sent on attempt 2 of 3").doesNotContain(ADDRESS);
    }

    @Test
    void rejectsInvalidSettings() {
        assertThatThrownBy(() -> new RetryingNotificationSender(delegate, 0, Duration.ofSeconds(1), 2, fakeSleeper))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryingNotificationSender(delegate, 3, Duration.ofSeconds(-1), 2, fakeSleeper))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryingNotificationSender(delegate, 3, Duration.ofSeconds(1), 0.5, fakeSleeper))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
