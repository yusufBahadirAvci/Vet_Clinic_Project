package com.vetclinic.auth;

/** Lets integration tests in other packages clear the in-memory OTP limits (decision 15) without widening the API. */
public final class OtpRateLimiterTestSupport {

    private OtpRateLimiterTestSupport() {
    }

    public static void reset(OtpRateLimiter limiter) {
        limiter.reset();
    }
}
