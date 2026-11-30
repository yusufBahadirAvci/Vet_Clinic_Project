package com.vetclinic.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One in-memory, thread-safe store for every login limit. It never looks at the database, so a contact that is
 * not registered is limited in exactly the same way (and gets exactly the same messages) as a registered one.
 * <ul>
 *   <li><b>Per contact</b> (normalized e-mail or phone): at least {@link #MIN_INTERVAL} between two codes, at
 *       most {@link #MAX_PER_WINDOW} codes per {@link #WINDOW}, and at most {@link #MAX_FAILED_ATTEMPTS} wrong
 *       codes until the next code is issued.</li>
 *   <li><b>Per client address</b>: at most 10 code requests and 30 verify
 *       attempts per {@link #IP_WINDOW} by default, over all contacts. The numbers and an on/off switch are set with
 *       {@code vetclinic.rate-limit.per-ip.*} (off in the docker profile, where every request can share one address).</li>
 * </ul>
 * Every change goes through {@link ConcurrentHashMap#compute}, so parallel requests cannot slip past a limit.
 * The entries are immutable records that are replaced, never edited. Expired entries are removed by a sweep that
 * runs at most once per {@link #SWEEP_INTERVAL} (on the next call, no scheduler needed). The map is capped at
 * {@link #MAX_ENTRIES} keys: when it is full, requests for a key that is not stored yet are refused until the
 * sweep frees space. The state is lost on restart and is not shared between instances.
 */
@Component
public class OtpRateLimiter {

    static final Duration MIN_INTERVAL = Duration.ofSeconds(60);
    static final Duration WINDOW = Duration.ofHours(1);
    static final int MAX_PER_WINDOW = 5;
    static final int MAX_FAILED_ATTEMPTS = 5;

    static final Duration IP_WINDOW = Duration.ofMinutes(10);
    static final int IP_MAX_CODE_REQUESTS = 10;
    static final int IP_MAX_VERIFY_ATTEMPTS = 30;

    static final int MAX_ENTRIES = 50_000;
    static final Duration SWEEP_INTERVAL = Duration.ofMinutes(1);

    static final String BUSY_MESSAGE = "The service is busy. Please try again later.";

    private static final String CONTACT = "contact:";
    private static final String IP_CODE_REQUESTS = "ip-codes:";
    private static final String IP_VERIFY_ATTEMPTS = "ip-verify:";

    /** @param waitSeconds how long to wait before the next request (0 when allowed) */
    public record Decision(boolean allowed, long waitSeconds, String message) {

        static Decision allow() {
            return new Decision(true, 0, null);
        }

        static Decision tooSoon(long seconds) {
            return new Decision(false, seconds,
                    String.format(Locale.ROOT, "Please wait %s before requesting a new code", humanize(seconds)));
        }

        static Decision tooManyCodes(long seconds) {
            return new Decision(false, seconds,
                    String.format(Locale.ROOT, "Too many codes requested. Please try again in %s.", humanize(seconds)));
        }

        static Decision tooManyRequests(long seconds) {
            return new Decision(false, seconds,
                    String.format(Locale.ROOT, "Too many requests. Please try again in %s.", humanize(seconds)));
        }

        static Decision busy() {
            return new Decision(false, SWEEP_INTERVAL.toSeconds(), BUSY_MESSAGE);
        }
    }

    /**
     * Result of {@link #reserveVerifyAttempt}.
     *
     * @param allowed      false when the contact is already locked; the code must not be checked at all
     * @param lastAttempt  true when this was the final allowed attempt, so a wrong code locks the contact now
     */
    public record Attempt(boolean allowed, boolean lastAttempt) {
    }

    /** Immutable state of one key. {@code times} are the accepted requests inside the window, oldest first. */
    private record Entry(List<Instant> times, int failedAttempts, Instant expiresAt) {
    }

    private final Clock clock;
    private final boolean perIpEnabled;
    private final int ipMaxCodeRequests;
    private final int ipMaxVerifyAttempts;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepMillis = new AtomicLong();

    /** Per-address limits on, with the default numbers. */
    public OtpRateLimiter(Clock clock) {
        this(clock, true, IP_MAX_CODE_REQUESTS, IP_MAX_VERIFY_ATTEMPTS);
    }

    @Autowired
    public OtpRateLimiter(Clock clock,
                          @Value("${vetclinic.rate-limit.per-ip.enabled:true}") boolean perIpEnabled,
                          @Value("${vetclinic.rate-limit.per-ip.max-code-requests:10}") int ipMaxCodeRequests,
                          @Value("${vetclinic.rate-limit.per-ip.max-verify-attempts:30}") int ipMaxVerifyAttempts) {
        this.clock = clock;
        this.perIpEnabled = perIpEnabled;
        this.ipMaxCodeRequests = ipMaxCodeRequests;
        this.ipMaxVerifyAttempts = ipMaxVerifyAttempts;
    }

    // ---- code requests per contact ----

    /** Checks the limits without counting a request (used to show the countdown). */
    public Decision check(String contact) {
        Instant now = clock.instant();
        Entry entry = entries.get(CONTACT + contact);
        return entry == null ? Decision.allow() : evaluate(recent(entry.times(), now, WINDOW), now);
    }

    /**
     * Checks the limits and, when the request is allowed, counts it and clears the wrong-code counter, all in one
     * atomic step.
     */
    public Decision tryAcquire(String contact) {
        Instant now = clock.instant();
        String key = CONTACT + contact;
        if (isFull(key, now)) {
            return Decision.busy();
        }
        AtomicReference<Decision> result = new AtomicReference<>();
        entries.compute(key, (k, existing) -> {
            List<Instant> times = existing == null ? List.of() : recent(existing.times(), now, WINDOW);
            Decision decision = evaluate(times, now);
            result.set(decision);
            if (!decision.allowed()) {
                return existing;
            }
            List<Instant> updated = new ArrayList<>(times);
            updated.add(now);
            return new Entry(List.copyOf(updated), 0, now.plus(WINDOW));
        });
        return result.get();
    }

    private static Decision evaluate(List<Instant> times, Instant now) {
        if (times.size() >= MAX_PER_WINDOW) {
            return Decision.tooManyCodes(secondsUntil(times.get(0).plus(WINDOW), now));
        }
        if (!times.isEmpty()) {
            Instant next = times.get(times.size() - 1).plus(MIN_INTERVAL);
            if (next.isAfter(now)) {
                return Decision.tooSoon(secondsUntil(next, now));
            }
        }
        return Decision.allow();
    }

    // ---- wrong codes per contact ----

    /**
     * Takes one verify attempt before the code is compared, so parallel guesses cannot all be checked: only
     * {@link #MAX_FAILED_ATTEMPTS} of them get through until a new code is issued.
     */
    public Attempt reserveVerifyAttempt(String contact) {
        Instant now = clock.instant();
        String key = CONTACT + contact;
        if (isFull(key, now)) {
            return new Attempt(false, false);
        }
        AtomicReference<Attempt> result = new AtomicReference<>();
        entries.compute(key, (k, existing) -> {
            Entry current = existing == null ? new Entry(List.of(), 0, now.plus(WINDOW)) : existing;
            if (current.failedAttempts() >= MAX_FAILED_ATTEMPTS) {
                result.set(new Attempt(false, false));
                return current;
            }
            int attempts = current.failedAttempts() + 1;
            result.set(new Attempt(true, attempts >= MAX_FAILED_ATTEMPTS));
            return new Entry(current.times(), attempts, now.plus(WINDOW));
        });
        return result.get();
    }

    /** A correct code was entered: forgets the wrong attempts but keeps the code-request history. */
    public void clearFailedAttempts(String contact) {
        entries.computeIfPresent(CONTACT + contact,
                (k, existing) -> new Entry(existing.times(), 0, existing.expiresAt()));
    }

    // ---- per client address ----

    /** Counts a code request (POST /login or /login/resend) from this address. */
    public Decision tryAcquireCodeRequestFromAddress(String address) {
        return tryAcquireAddress(IP_CODE_REQUESTS + address, ipMaxCodeRequests);
    }

    /** Counts a verify attempt (POST /login/verify) from this address. */
    public Decision tryAcquireVerifyFromAddress(String address) {
        return tryAcquireAddress(IP_VERIFY_ATTEMPTS + address, ipMaxVerifyAttempts);
    }

    private Decision tryAcquireAddress(String key, int max) {
        if (!perIpEnabled) {
            return Decision.allow();
        }
        Instant now = clock.instant();
        if (isFull(key, now)) {
            return Decision.busy();
        }
        AtomicReference<Decision> result = new AtomicReference<>();
        entries.compute(key, (k, existing) -> {
            List<Instant> times = existing == null ? List.of() : recent(existing.times(), now, IP_WINDOW);
            if (times.size() >= max) {
                result.set(Decision.tooManyRequests(secondsUntil(times.get(0).plus(IP_WINDOW), now)));
                return existing;
            }
            List<Instant> updated = new ArrayList<>(times);
            updated.add(now);
            result.set(Decision.allow());
            return new Entry(List.copyOf(updated), 0, now.plus(IP_WINDOW));
        });
        return result.get();
    }

    // ---- housekeeping ----

    /**
     * True when the key is new and the map is at its cap even after removing expired entries. The cap is a soft
     * limit: threads that pass this check at the same moment can overshoot it by at most their own number.
     */
    private boolean isFull(String key, Instant now) {
        sweepIfDue(now);
        if (entries.containsKey(key) || entries.size() < MAX_ENTRIES) {
            return false;
        }
        sweep(now);
        return entries.size() >= MAX_ENTRIES && !entries.containsKey(key);
    }

    private void sweepIfDue(Instant now) {
        long last = lastSweepMillis.get();
        long nowMillis = now.toEpochMilli();
        if (nowMillis - last >= SWEEP_INTERVAL.toMillis() && lastSweepMillis.compareAndSet(last, nowMillis)) {
            sweep(now);
        }
    }

    private void sweep(Instant now) {
        // Removes an entry only if it is still the same object, so an entry updated meanwhile is kept.
        entries.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
    }

    /** Forgets everything; tests share one application context and need a clean store. */
    void reset() {
        entries.clear();
        lastSweepMillis.set(0);
    }

    int size() {
        return entries.size();
    }

    // ---- helpers ----

    private static List<Instant> recent(List<Instant> times, Instant now, Duration window) {
        Instant limit = now.minus(window);
        return times.stream().filter(time -> time.isAfter(limit)).toList();
    }

    /** Whole seconds until {@code target}, rounded up, at least 1. */
    private static long secondsUntil(Instant target, Instant now) {
        long millis = Duration.between(now, target).toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }

    /** "1 second", "45 seconds", "1 minute", "37 minutes": waits over a minute are shown in minutes. */
    static String humanize(long seconds) {
        if (seconds <= 60) {
            return seconds == 1 ? "1 second" : seconds + " seconds";
        }
        long minutes = (seconds + 59) / 60;
        return minutes + " minutes";
    }
}
