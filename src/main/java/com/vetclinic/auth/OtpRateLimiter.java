package com.vetclinic.auth;

import com.vetclinic.auth.repository.OtpCodeRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Limits how often a login code can be requested for one destination:
 * at least {@link #MIN_INTERVAL} between two codes and at most {@link #MAX_PER_WINDOW} per {@link #WINDOW}.
 * <p>
 * The limit uses both the {@code otp_codes} table (every browser) and the request history in the caller's
 * session. The session part is what makes unregistered contacts behave like registered ones: they have no
 * rows in the table, but they still get the same wait messages.
 */
@Component
public class OtpRateLimiter {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(60);
    static final Duration WINDOW = Duration.ofHours(1);
    static final int MAX_PER_WINDOW = 5;
    static final String TOO_MANY_MESSAGE = "Too many codes requested. Please try again in an hour.";

    /** @param waitSeconds how long to wait before the next request (0 when allowed) */
    public record Decision(boolean allowed, long waitSeconds, String message) {

        static Decision allow() {
            return new Decision(true, 0, null);
        }

        static Decision tooSoon(long seconds) {
            String unit = seconds == 1 ? "second" : "seconds";
            return new Decision(false, seconds,
                    String.format(Locale.ROOT, "Please wait %d %s before requesting a new code", seconds, unit));
        }

        static Decision tooMany() {
            return new Decision(false, WINDOW.toSeconds(), TOO_MANY_MESSAGE);
        }
    }

    private final OtpCodeRepository otpCodeRepository;
    private final Clock clock;

    public OtpRateLimiter(OtpCodeRepository otpCodeRepository, Clock clock) {
        this.otpCodeRepository = otpCodeRepository;
        this.clock = clock;
    }

    /** Checks the limits without counting a request (used to show the countdown). */
    public Decision check(String contact, OtpRequestHistory history) {
        Instant now = clock.instant();
        Instant windowStart = now.minus(WINDOW);
        List<Instant> fromSession = history.recent(contact, now, WINDOW);

        // Every request that sent a code is in both places, so the larger number is the real one.
        long count = Math.max(otpCodeRepository.countByDestinationAndCreatedAtAfter(
                contact, windowStart.atOffset(ZoneOffset.UTC)), fromSession.size());
        if (count >= MAX_PER_WINDOW) {
            return Decision.tooMany();
        }

        Optional<Instant> lastInDatabase = otpCodeRepository.findTopByDestinationOrderByCreatedAtDesc(contact)
                .map(otp -> otp.getCreatedAt().toInstant());
        Optional<Instant> lastInSession = fromSession.stream().max(Instant::compareTo);
        Optional<Instant> last = lastInDatabase.isPresent() && lastInSession.isPresent()
                ? Optional.of(lastInDatabase.get().isAfter(lastInSession.get()) ? lastInDatabase.get() : lastInSession.get())
                : lastInDatabase.or(() -> lastInSession);

        if (last.isPresent()) {
            Duration elapsed = Duration.between(last.get(), now);
            if (elapsed.compareTo(MIN_INTERVAL) < 0) {
                long wait = MIN_INTERVAL.minus(elapsed).plusMillis(999).toSeconds();
                return Decision.tooSoon(Math.min(Math.max(wait, 1), MIN_INTERVAL.toSeconds()));
            }
        }
        return Decision.allow();
    }

    /** Checks the limits and, when the request is allowed, counts it in the session history. */
    public Decision tryAcquire(String contact, OtpRequestHistory history) {
        Decision decision = check(contact, history);
        if (decision.allowed()) {
            history.record(contact, clock.instant(), WINDOW);
        }
        return decision;
    }
}
