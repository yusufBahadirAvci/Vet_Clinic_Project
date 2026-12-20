# ADR 0001: Passwordless login with one-time codes

- **Status:** Accepted
- **Date:** 2026-10-30 (decided in task C1, written in this format on 2026-12-20)

## Context
Pet owners visit the site rarely, often only to look at a vaccination card. A password would be forgotten,
which means a "forgot password" flow, password rules and stored password hashes. Owners cannot register
themselves (the clinic links a pet to its owner), so the clinic already has a verified e-mail address or
phone number for every user.

## Decision
Users log in with a 6-digit one-time code sent to the e-mail address or phone number the clinic has on
record. The code is made with `SecureRandom`, stored only as a BCrypt hash, valid for 5 minutes and usable
once. A code is cancelled after 5 wrong attempts; a new code can be requested after 60 seconds, at most
5 per hour. The request page shows the same message whether the contact is registered or not.

## Consequences
- **Good:** no passwords to store, reset or leak; the login flow is the same for owners and veterinarians.
- **Good:** the attempt and rate limits make guessing a code impractical.
- **Bad:** login depends on the mail server (and later an SMS provider). If e-mail does not arrive, the
  user cannot log in. ADR 0004 reduces this risk for short outages.
- **Bad:** the rate limits are kept in memory (decision 15 in `docs/decisions.md`), so they reset when the
  application restarts and would not be shared between several instances.
