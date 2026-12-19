# 3. Security measures

> Author: Ceylin (C7) · Related: `docs/requirements.md` (NFR-01…NFR-07), `docs/decisions.md`

| Threat | Measure | Where |
|---|---|---|
| Guessing a login code | 6-digit code, valid 5 minutes, single use, at most 5 wrong attempts per code | `OtpService`, `OtpRateLimiter` |
| Flooding a user with codes | At least 60 s between codes and at most 5 codes per hour for one contact; per-address limits (10 code requests and 30 verify attempts per 10 minutes by default) | `OtpRateLimiter`, `LoginController` |
| Learning who is registered | Same message and same limits for known and unknown contacts; a dummy BCrypt check keeps the timing equal | `LoginController`, `OtpService` |
| Stolen database | Codes are stored as BCrypt hashes, never in plain text | `OtpService`, `PasswordEncoder` bean |
| Seeing another owner's data (IDOR) | Every owner query has an ownership condition (`findByIdAndOwnerId`); a record that is missing or belongs to someone else gives **404** | `PetProfileFacade`, `PetRepository` |
| Cross-site request forgery | CSRF protection stays on for all `POST` requests; a new token is issued after login | `SecurityConfig`, `SessionLoginService` |
| Session fixation | `request.changeSessionId()` at login | `SessionLoginService` |
| Stale access | The user is re-read on every request; a deactivated or re-roled user is logged out | `SessionRevalidationFilter` |
| Session theft | `HttpOnly` cookie, `SameSite=Lax`, 30 minute timeout | `application.yaml` |
| Wrong role | `/my/**` only OWNER, `/vet/**` only VET; anonymous users are sent to `/login` | `SecurityConfig` |
| Development login in production | `/dev/login` exists only in the `dev` profile; tests check that it is absent in `test` and `docker` | `DevLoginController` (`@Profile("dev")`), `DevLoginDisabledTest`, `DevLoginDisabledInDockerProfileTest` |
| Leaking personal data in logs | Codes are never logged; phone numbers and e-mails are masked (`c*****@gmail.com`, `+90532*****67`); mail exceptions are logged by class name only | `LogMasker`, `EmailSender`, `AsyncNotificationDispatcher` |
| Unsafe photo links | Only allowed photo URLs are rendered | `common.PhotoUrls` |
| Mail header injection | Control characters are removed from values put in subjects and bodies | `MessageTemplates` |

## 3.1 Why 404 and not 403

A 403 answer to `/my/pets/42` tells an attacker that pet 42 exists and belongs to someone else. A 404 gives the same
answer as for a pet that never existed.

## 3.2 Why the limits are in memory

`OtpRateLimiter` keeps its counters in a `ConcurrentHashMap` and changes them with `compute`, so the check and the
record happen in one step and parallel requests cannot slip past a limit. It never looks at the database, so a contact
without an account is limited exactly like a registered one without a new table. The trade-off (recorded in
`docs/decisions.md`): the counters are lost on restart and are not shared between several application instances. A
shared store such as a database table or Redis would be needed for that. The per-address limits are turned off in the
`docker` profile because behind Docker's network every request can appear to come from one address, which would lock
the demo. The per-code attempt limit in the database stays on everywhere.

## 3.3 KVKK (Turkish personal data law)

- A privacy notice is published at `/privacy` and linked from the footer, the owner form in the vet panel and the adoption application form.
- Consent is required before personal data is stored: a veterinarian must confirm consent when creating an owner (`kvkk_consent_at`), and a visitor cannot send an adoption application without ticking the consent box (`kvkk_consent`).
- Data kept is the minimum the clinic needs: name, one contact, pets and vaccinations.
- Owners can only see their own data; logs hold no codes and no full contact details.
- Users are deactivated, not deleted, so records stay consistent.

## 3.4 Tests

`SecurityIT` covers: owner A opening owner B's pet gives 404, an owner on `/vet` gets 403, an anonymous user is
redirected to `/login`, a `POST` without CSRF token is refused, the session ID changes after login, the second code
request within 60 seconds and the sixth within an hour are refused, and the log output contains no code and no full
phone number. In addition: `OtpRateLimiterTest`, `LogMaskerTest`, `SecurityConfigTest`, `OwnerPortalControllerIT`, `NoInlineScriptHandlersTest`.
