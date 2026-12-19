# 1. Authentication design

> Author: Ceylin (C7) · Related: `docs/requirements.md` (FR-01…FR-06, NFR-01…NFR-04), `docs/uml/otp-login-sequence.puml`

## 1.1 Goal

Pet owners visit the site rarely, so a password they forget is a worse experience than a code sent to the contact the
clinic already knows. Veterinarians use the same flow. Nobody can register: a veterinarian creates owners, or the system
creates one when an adoption is approved. This keeps the link "this person owns this pet" under the clinic's control.

## 1.2 Flow

1. **Request.** The user types an e-mail address or a mobile number in one field (`POST /login`).
   `ContactNormalizer` turns it into one canonical form (lower-case e-mail, or `+905XXXXXXXXX`), so `0532 123 45 67`
   and `+905321234567` are the same user. An invalid value is a form error.
2. **Code.** `OtpService.requestCode` finds an active user with that contact. If there is one it marks the user's older
   unused codes as used, generates a 6-digit code with `SecureRandom`, stores only its **BCrypt hash** with an expiry
   of 5 minutes, and queues the message (e-mail if an e-mail was typed, SMS if a phone number was typed).
3. **Verify.** On `POST /login/verify` `OtpService.verifyCode` compares the code with the hash of the latest code for
   that contact. The code in the message stands on its own line without punctuation, and `VerifyForm` keeps only the
   digits of what was typed, so a pasted `353 621` or `353621.` still works. On success `SessionLoginService.loginAs` puts the user in the HTTP session and the controller
   redirects a veterinarian to `/vet` and an owner to `/my/pets`.
4. **Resend / logout.** `POST /login/resend` asks for a new code (subject to the limits in chapter 3);
   `POST /logout` ends the session.

## 1.3 Design decisions

| Decision | Reason |
|---|---|
| One-time code instead of passwords | No password storage, reset flow or weak-password problem. A code is short-lived, single use and goes only to a contact the clinic registered. |
| Sessions instead of JWT | The pages are rendered on the server; there is no separate client. A session can be ended on the server and Spring Security's CSRF protection is built for it. |
| Same answer for known and unknown contacts | The page always says "If your details are registered, a verification code has been sent", so the form cannot be used to find out who is a customer. Unknown contacts also spend one BCrypt check on a dummy hash, so the response takes as long as for a real user. |
| `verifyCode` returns a result, it does not throw | `verifyCode` is `@Transactional`. If a wrong code threw an exception, the transaction would roll back and the increase of `attempt_count` would be lost, so the 5-attempt limit would never trigger. The method returns `SUCCESS(user)`, `INVALID` or `LOCKED` instead (CLAUDE.md rule 12). |
| Attempt is taken before the comparison | `takeAttempt` is one conditional `UPDATE ... WHERE attempt_count < 5`. Parallel guesses cannot all be checked against a code that has already run out of attempts. Marking the code used is also a conditional update, so a code works once. |
| Time through `Clock` | Expiry is `now + 5 minutes` using the injected `Clock` (Europe/Istanbul), so tests use a fixed clock and no test sleeps. |

## 1.4 Classes

| Class | Role |
|---|---|
| `auth.web.LoginController` | Pages and form handling. Chooses the message from the result and the limiter; contains no business rules. |
| `auth.OtpService` | Creates and verifies codes. |
| `auth.OtpCodeGenerator` | `SecureRandom` code, 000000–999999, zero-padded. |
| `auth.OtpRateLimiter` | Resend and attempt limits (chapter 3). |
| `auth.SessionLoginService` | Creates the security context, stores it in the session, renews the session ID. |
| `auth.SessionRevalidationFilter` | Re-reads the user on every request (chapter 3). |
| `auth.CurrentUserService` | `requireUserId()`, `requireUser()`, `currentUserId()` for the rest of the application. |
| `auth.SecurityConfig` | URL access map, CSRF on, form login and HTTP basic off. |
| `VetclinicApplication` | Excludes `UserDetailsServiceAutoConfiguration`: there is no username/password login, so Spring Boot's default in-memory user (and its generated password in the log) is not created. |

## 1.5 Tests

- `OtpServiceTest` (fixed clock): correct code, expired code (5 min + 1 s), reuse, five wrong codes, new code cancels the old one, unknown contact sends nothing, no plain code in the database.
- `OtpAttemptIT` (real PostgreSQL through Testcontainers): after five wrong attempts `attempt_count = 5` and the right code is refused. A mock cannot catch the rollback problem; only this test can.
- `LoginFlowIT`: request a code, replace its hash with a known one, verify, then open `/my/pets`.
- `VerifyFormTest`: spaces and punctuation around a pasted code are removed; very long input is not cleaned.
- `NoDefaultUserIT`: the application context has no `UserDetailsService`.
- `LoginControllerTest`, `SecurityConfigTest`, `SessionLoginServiceTest`, `CurrentUserServiceTest`.
