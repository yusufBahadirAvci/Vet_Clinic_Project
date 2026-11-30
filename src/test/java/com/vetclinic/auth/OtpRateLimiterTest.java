package com.vetclinic.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class OtpRateLimiterTest {

    private static final String CONTACT = "+905321234567";
    private static final String OTHER_CONTACT = "ayse@example.com";

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-10-31T09:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final OtpRateLimiter limiter = new OtpRateLimiter(clock);

    // ---- one code per 60 seconds, five per hour ----

    @Test
    void firstRequestIsAllowed() {
        assertThat(limiter.check(CONTACT).allowed()).isTrue();
        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
    }

    @Test
    void secondRequestWithinSixtySecondsGetsTheWaitMessage() {
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofSeconds(18));

        OtpRateLimiter.Decision decision = limiter.tryAcquire(CONTACT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.waitSeconds()).isEqualTo(42);
        assertThat(decision.message()).isEqualTo("Please wait 42 seconds before requesting a new code");
    }

    @Test
    void lastSecondIsSingular() {
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofSeconds(59));

        assertThat(limiter.check(CONTACT).message()).isEqualTo("Please wait 1 second before requesting a new code");
    }

    @Test
    void requestIsAllowedAgainAfterSixtySeconds() {
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofSeconds(60));

        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
    }

    @Test
    void refusedRequestDoesNotRestartTheWait() {
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofSeconds(30));
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofSeconds(30));

        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
    }

    @Test
    void checkDoesNotCountARequest() {
        for (int i = 0; i < 10; i++) {
            limiter.check(CONTACT);
        }

        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
    }

    @Test
    void sixthRequestInAnHourIsRefusedAndTheWaitIsShownInMinutes() {
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
            clock.advance(Duration.ofSeconds(61));
        }
        // The first request was 305 seconds ago, so it leaves the window in 3295 seconds, about 55 minutes.

        OtpRateLimiter.Decision decision = limiter.tryAcquire(CONTACT);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.waitSeconds()).isEqualTo(3295);
        assertThat(decision.message()).isEqualTo("Too many codes requested. Please try again in 55 minutes.");
    }

    @Test
    void windowSlidesSoARequestIsPossibleAgainWhenTheOldestOneLeaves() {
        for (int i = 0; i < 5; i++) {
            limiter.tryAcquire(CONTACT);
            clock.advance(Duration.ofSeconds(61));
        }
        clock.advance(Duration.ofSeconds(3295));

        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();
    }

    @Test
    void contactsAreLimitedIndependently() {
        limiter.tryAcquire(CONTACT);

        assertThat(limiter.tryAcquire(OTHER_CONTACT).allowed()).isTrue();
    }

    @Test
    void waitsAreShownInMinutesOnlyWhenLongerThanAMinute() {
        assertThat(OtpRateLimiter.humanize(1)).isEqualTo("1 second");
        assertThat(OtpRateLimiter.humanize(60)).isEqualTo("60 seconds");
        assertThat(OtpRateLimiter.humanize(61)).isEqualTo("2 minutes");
        assertThat(OtpRateLimiter.humanize(3600)).isEqualTo("60 minutes");
        assertThat(OtpRateLimiter.humanize(3295)).isEqualTo("55 minutes");
    }

    @Test
    void parallelRequestsForOneContactLetExactlyOneThrough() throws Exception {
        List<Boolean> results = runInParallel(50, () -> limiter.tryAcquire(CONTACT).allowed());

        assertThat(results).filteredOn(allowed -> allowed).hasSize(1);
    }

    // ---- wrong codes ----

    @Test
    void fiveAttemptsAreAllowedAndTheFifthIsMarkedAsTheLast() {
        for (int i = 1; i <= 4; i++) {
            OtpRateLimiter.Attempt attempt = limiter.reserveVerifyAttempt(CONTACT);
            assertThat(attempt.allowed()).isTrue();
            assertThat(attempt.lastAttempt()).isFalse();
        }
        OtpRateLimiter.Attempt fifth = limiter.reserveVerifyAttempt(CONTACT);
        assertThat(fifth.allowed()).isTrue();
        assertThat(fifth.lastAttempt()).isTrue();

        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isFalse();
    }

    @Test
    void parallelAttemptsCannotGoPastTheLimit() throws Exception {
        List<Boolean> results = runInParallel(100, () -> limiter.reserveVerifyAttempt(CONTACT).allowed());

        assertThat(results).filteredOn(allowed -> allowed).hasSize(OtpRateLimiter.MAX_FAILED_ATTEMPTS);
    }

    @Test
    void aNewCodeUnlocksTheContact() {
        for (int i = 0; i < 5; i++) {
            limiter.reserveVerifyAttempt(CONTACT);
        }
        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isFalse();
        // Locked, but the contact never asked for a code: the first request is allowed and unlocks it.
        assertThat(limiter.tryAcquire(CONTACT).allowed()).isTrue();

        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isTrue();
    }

    @Test
    void aRefusedCodeRequestDoesNotUnlockTheContact() {
        limiter.tryAcquire(CONTACT);
        for (int i = 0; i < 5; i++) {
            limiter.reserveVerifyAttempt(CONTACT);
        }

        assertThat(limiter.tryAcquire(CONTACT).allowed()).isFalse();

        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isFalse();
    }

    @Test
    void aCorrectCodeClearsTheFailuresButKeepsTheRequestHistory() {
        limiter.tryAcquire(CONTACT);
        limiter.reserveVerifyAttempt(CONTACT);
        limiter.reserveVerifyAttempt(CONTACT);

        limiter.clearFailedAttempts(CONTACT);

        for (int i = 1; i <= 5; i++) {
            assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isTrue();
        }
        assertThat(limiter.check(CONTACT).allowed()).isFalse();
    }

    @Test
    void lockoutEndsWhenTheEntryExpires() {
        for (int i = 0; i < 5; i++) {
            limiter.reserveVerifyAttempt(CONTACT);
        }
        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isFalse();

        clock.advance(OtpRateLimiter.WINDOW.plusSeconds(1));
        limiter.tryAcquire(OTHER_CONTACT);   // the next call after the sweep interval removes expired entries

        assertThat(limiter.reserveVerifyAttempt(CONTACT).allowed()).isTrue();
    }

    // ---- per client address ----

    @Test
    void eleventhCodeRequestFromOneAddressInTenMinutesIsRefused() {
        for (int i = 0; i < OtpRateLimiter.IP_MAX_CODE_REQUESTS; i++) {
            assertThat(limiter.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
        }

        OtpRateLimiter.Decision decision = limiter.tryAcquireCodeRequestFromAddress("10.0.0.1");

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.message()).isEqualTo("Too many requests. Please try again in 10 minutes.");
        assertThat(limiter.tryAcquireCodeRequestFromAddress("10.0.0.2").allowed()).isTrue();
    }

    @Test
    void addressLimitIsFreeAgainAfterTheWindow() {
        for (int i = 0; i < OtpRateLimiter.IP_MAX_CODE_REQUESTS; i++) {
            limiter.tryAcquireCodeRequestFromAddress("10.0.0.1");
        }
        clock.advance(OtpRateLimiter.IP_WINDOW);

        assertThat(limiter.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
    }

    @Test
    void verifyAttemptsFromOneAddressAreLimitedSeparatelyFromCodeRequests() {
        for (int i = 0; i < OtpRateLimiter.IP_MAX_VERIFY_ATTEMPTS; i++) {
            assertThat(limiter.tryAcquireVerifyFromAddress("10.0.0.1").allowed()).isTrue();
        }

        assertThat(limiter.tryAcquireVerifyFromAddress("10.0.0.1").allowed()).isFalse();
        assertThat(limiter.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
    }

    @Test
    void parallelRequestsFromOneAddressCannotGoPastTheLimit() throws Exception {
        List<Boolean> results = runInParallel(100, () -> limiter.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed());

        assertThat(results).filteredOn(allowed -> allowed).hasSize(OtpRateLimiter.IP_MAX_CODE_REQUESTS);
    }

    @Test
    void addressLimitsCanBeSwitchedOff() {
        OtpRateLimiter off = new OtpRateLimiter(clock, false, 10, 30);

        for (int i = 0; i < 100; i++) {
            assertThat(off.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
            assertThat(off.tryAcquireVerifyFromAddress("10.0.0.1").allowed()).isTrue();
        }
        assertThat(off.size()).isZero();
    }

    @Test
    void addressLimitNumbersAreConfigurable() {
        OtpRateLimiter custom = new OtpRateLimiter(clock, true, 2, 3);

        assertThat(custom.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
        assertThat(custom.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isTrue();
        assertThat(custom.tryAcquireCodeRequestFromAddress("10.0.0.1").allowed()).isFalse();
        for (int i = 0; i < 3; i++) {
            assertThat(custom.tryAcquireVerifyFromAddress("10.0.0.1").allowed()).isTrue();
        }
        assertThat(custom.tryAcquireVerifyFromAddress("10.0.0.1").allowed()).isFalse();
    }

    // ---- memory ----

    @Test
    void expiredEntriesAreRemovedBySweeping() {
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire("+90532000" + String.format("%04d", i));
        }
        assertThat(limiter.size()).isEqualTo(100);

        clock.advance(OtpRateLimiter.WINDOW.plusSeconds(1));
        limiter.tryAcquire(CONTACT);

        assertThat(limiter.size()).isEqualTo(1);
    }

    @Test
    void entriesThatAreStillNeededSurviveTheSweep() {
        limiter.tryAcquire(CONTACT);
        clock.advance(Duration.ofMinutes(30));
        for (int i = 0; i < 5; i++) {
            limiter.reserveVerifyAttempt(OTHER_CONTACT);
        }
        clock.advance(Duration.ofMinutes(31));
        limiter.tryAcquire("another@example.com");   // CONTACT is 61 minutes old and goes, OTHER_CONTACT stays

        assertThat(limiter.size()).isEqualTo(2);
        assertThat(limiter.reserveVerifyAttempt(OTHER_CONTACT).allowed()).isFalse();
    }

    @Test
    void mapStopsGrowingAtTheCapButKnownKeysKeepWorking() {
        for (int i = 0; i < OtpRateLimiter.MAX_ENTRIES; i++) {
            limiter.tryAcquire("c" + i);
        }
        assertThat(limiter.size()).isEqualTo(OtpRateLimiter.MAX_ENTRIES);

        OtpRateLimiter.Decision newKey = limiter.tryAcquire("one-too-many");
        assertThat(newKey.allowed()).isFalse();
        assertThat(newKey.message()).isEqualTo(OtpRateLimiter.BUSY_MESSAGE);
        assertThat(limiter.size()).isEqualTo(OtpRateLimiter.MAX_ENTRIES);
        assertThat(limiter.tryAcquire("c0").message()).startsWith("Please wait ");

        clock.advance(OtpRateLimiter.WINDOW.plusSeconds(1));
        assertThat(limiter.tryAcquire("one-too-many").allowed()).isTrue();
        assertThat(limiter.size()).isEqualTo(1);
    }

    private static <T> List<T> runInParallel(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
