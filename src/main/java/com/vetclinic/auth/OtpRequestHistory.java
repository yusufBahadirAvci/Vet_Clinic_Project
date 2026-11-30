package com.vetclinic.auth;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Code requests made from one browser session, per contact. It lets the rate limiter answer the same way for
 * registered and unregistered contacts: an unknown contact has no rows in {@code otp_codes}, so the session
 * is the only place its request times can be kept. Stored in the HTTP session, hence {@link Serializable}.
 */
public class OtpRequestHistory implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Map<String, List<Instant>> requestsByContact = new HashMap<>();

    /** Request times for the contact that are newer than {@code window} before {@code now}. */
    public List<Instant> recent(String contact, Instant now, Duration window) {
        Instant limit = now.minus(window);
        return requestsByContact.getOrDefault(contact, List.of()).stream()
                .filter(time -> time.isAfter(limit))
                .toList();
    }

    /** Records a request and drops times older than {@code window}, so the session does not grow. */
    public void record(String contact, Instant now, Duration window) {
        List<Instant> times = new ArrayList<>(recent(contact, now, window));
        times.add(now);
        requestsByContact.put(contact, times);
    }
}
