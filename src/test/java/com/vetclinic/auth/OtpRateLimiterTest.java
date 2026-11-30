package com.vetclinic.auth;

import com.vetclinic.auth.domain.OtpCode;
import com.vetclinic.auth.repository.OtpCodeRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OtpRateLimiterTest {

    private static final String CONTACT = "+905321234567";
    private static final Instant NOW = Instant.parse("2026-10-31T09:00:00Z");

    private final OtpCodeRepository repository = mock(OtpCodeRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("Europe/Istanbul"));
    private final OtpRateLimiter limiter = new OtpRateLimiter(repository, clock);
    private final OtpRequestHistory history = new OtpRequestHistory();

    @Test
    void firstRequestIsAllowed() {
        assertThat(limiter.check(CONTACT, history).allowed()).isTrue();
    }

    @Test
    void secondRequestWithinSixtySecondsGetsTheWaitMessageFromTheDatabase() {
        givenLastCodeAt(NOW.minusSeconds(18));

        OtpRateLimiter.Decision decision = limiter.check(CONTACT, history);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.waitSeconds()).isEqualTo(42);
        assertThat(decision.message()).isEqualTo("Please wait 42 seconds before requesting a new code");
    }

    @Test
    void oneSecondLeftUsesTheSingular() {
        givenLastCodeAt(NOW.minusSeconds(59));

        assertThat(limiter.check(CONTACT, history).message())
                .isEqualTo("Please wait 1 second before requesting a new code");
    }

    @Test
    void requestIsAllowedAfterSixtySeconds() {
        givenLastCodeAt(NOW.minusSeconds(60));

        assertThat(limiter.check(CONTACT, history).allowed()).isTrue();
    }

    @Test
    void unregisteredContactGetsTheSameWaitMessageFromTheSession() {
        // No rows in otp_codes: only the session knows about the first request.
        history.record(CONTACT, NOW.minusSeconds(18), OtpRateLimiter.WINDOW);

        OtpRateLimiter.Decision decision = limiter.check(CONTACT, history);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.message()).isEqualTo("Please wait 42 seconds before requesting a new code");
    }

    @Test
    void tryAcquireCountsOnlyAllowedRequests() {
        assertThat(limiter.tryAcquire(CONTACT, history).allowed()).isTrue();
        assertThat(limiter.tryAcquire(CONTACT, history).allowed()).isFalse();

        assertThat(history.recent(CONTACT, NOW, OtpRateLimiter.WINDOW)).hasSize(1);
    }

    @Test
    void sixthCodeInAnHourIsRefusedEvenWhenTheLastOneIsOld() {
        givenLastCodeAt(NOW.minus(Duration.ofMinutes(10)));
        when(repository.countByDestinationAndCreatedAtAfter(eq(CONTACT), any())).thenReturn(5L);

        OtpRateLimiter.Decision decision = limiter.check(CONTACT, history);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.message()).isEqualTo("Too many codes requested. Please try again in an hour.");
    }

    @Test
    void fourCodesInAnHourStillAllowTheFifth() {
        givenLastCodeAt(NOW.minus(Duration.ofMinutes(10)));
        when(repository.countByDestinationAndCreatedAtAfter(eq(CONTACT), any())).thenReturn(4L);

        assertThat(limiter.check(CONTACT, history).allowed()).isTrue();
    }

    @Test
    void unregisteredContactAlsoHitsTheHourlyLimit() {
        for (int i = 1; i <= 5; i++) {
            history.record(CONTACT, NOW.minus(Duration.ofMinutes(10L * i)), OtpRateLimiter.WINDOW);
        }

        assertThat(limiter.check(CONTACT, history).message())
                .isEqualTo("Too many codes requested. Please try again in an hour.");
    }

    @Test
    void requestsOlderThanAnHourDoNotCount() {
        history.record(CONTACT, NOW.minus(Duration.ofMinutes(61)), Duration.ofDays(1));

        assertThat(limiter.check(CONTACT, history).allowed()).isTrue();
    }

    @Test
    void otherContactsAreNotAffected() {
        history.record(CONTACT, NOW.minusSeconds(5), OtpRateLimiter.WINDOW);

        assertThat(limiter.check("+905329999999", history).allowed()).isTrue();
    }

    private void givenLastCodeAt(Instant createdAt) {
        OtpCode otp = new OtpCode();
        otp.setDestination(CONTACT);
        otp.setCreatedAt(createdAt.atOffset(ZoneOffset.UTC));
        when(repository.findTopByDestinationOrderByCreatedAtDesc(CONTACT)).thenReturn(Optional.of(otp));
    }
}
