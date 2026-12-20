package com.vetclinic.notification;

import com.vetclinic.common.LogMasker;
import com.vetclinic.notification.domain.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;

/**
 * Decorator around a {@link NotificationSender}: when a send fails, it tries again a few times and waits a bit
 * longer before each new try (exponential backoff). The wrapped sender has no retry code of its own, so the
 * same decorator can wrap a real SMS provider later without changing that provider's class.
 * <p>
 * It runs on the notification threads of {@link AsyncNotificationDispatcher}, so the waiting never blocks a web
 * request. Only the exception class and the masked destination are logged (CLAUDE.md rule 10).
 */
public class RetryingNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(RetryingNotificationSender.class);

    private final NotificationSender delegate;
    private final int maxAttempts;
    private final Duration initialDelay;
    private final double multiplier;
    private final Sleeper sleeper;

    /**
     * @param maxAttempts  total number of tries, 1 means no retry
     * @param initialDelay wait before the second try
     * @param multiplier   each following wait is the previous one times this value (at least 1)
     */
    public RetryingNotificationSender(NotificationSender delegate, int maxAttempts, Duration initialDelay,
                                      double multiplier, Sleeper sleeper) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        this.initialDelay = Objects.requireNonNull(initialDelay, "initialDelay");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException("initialDelay must not be negative");
        }
        if (multiplier < 1) {
            throw new IllegalArgumentException("multiplier must be at least 1");
        }
        this.maxAttempts = maxAttempts;
        this.multiplier = multiplier;
    }

    @Override
    public Channel channel() {
        return delegate.channel();
    }

    @Override
    public void send(String destination, String subject, String body) {
        Duration delay = initialDelay;
        for (int attempt = 1; ; attempt++) {
            try {
                delegate.send(destination, subject, body);
                if (attempt > 1) {
                    log.info("Notification to {} sent on attempt {} of {}", mask(destination), attempt, maxAttempts);
                }
                return;
            } catch (RuntimeException e) {
                if (attempt >= maxAttempts) {
                    if (maxAttempts > 1) {
                        log.warn("Giving up on the notification to {} after {} attempts ({})", mask(destination),
                                attempt, e.getClass().getSimpleName());
                    }
                    throw e;
                }
                log.warn("Attempt {} of {} to send a notification to {} failed ({}), trying again in {} ms",
                        attempt, maxAttempts, mask(destination), e.getClass().getSimpleName(), delay.toMillis());
                try {
                    sleeper.sleep(delay);
                } catch (InterruptedException interrupted) {
                    // The application is shutting down: stop retrying and keep the interrupt for the caller.
                    Thread.currentThread().interrupt();
                    throw e;
                }
                delay = Duration.ofMillis(Math.round(delay.toMillis() * multiplier));
            }
        }
    }

    private String mask(String destination) {
        return channel() == Channel.EMAIL ? LogMasker.maskEmail(destination) : LogMasker.maskPhone(destination);
    }

    /** Waits between tries. Tests pass a fake one so they do not really wait. */
    @FunctionalInterface
    public interface Sleeper {

        Sleeper THREAD_SLEEP = duration -> Thread.sleep(duration);

        void sleep(Duration duration) throws InterruptedException;
    }
}
