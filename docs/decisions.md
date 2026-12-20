# Architecture Decisions

## 1. Spring Boot 4.1.2 with Java 21

- **Date:** 2026-10-30
- **Decision:** Spring Boot 4.1.2 with Java 21
- **Rationale:** latest stable release on start.spring.io at project start; Java 21 is the LTS both team members use (Temurin 21)

## 2. Everything in English; project name VetClinic, package com.vetclinic

- **Date:** 2026-10-30
- **Decision:** code, class/method/variable names, all user-facing text (pages, buttons, messages, e-mails, SMS), docs, diagrams and commit messages are in English. The project is named VetClinic and the root package is `com.vetclinic`.
- **Rationale:** one language avoids mixed Turkish/English identifiers, keeps the code readable for any reviewer, and matches the Spring and Java ecosystem conventions. Turkish example messages in `docs/TASKS.md` only show the meaning and are implemented in English.

## 3. English enum values

- **Date:** 2026-10-30
- **Decision:** all enum values are English and stored as `VARCHAR` (`@Enumerated(EnumType.STRING)`): role `VET`, `OWNER`; species `CAT`, `DOG`, `BIRD`, `RABBIT`, `OTHER`; gender `MALE`, `FEMALE`, `UNKNOWN`; listing status `DRAFT`, `ACTIVE`, `RESERVED`, `ADOPTED`, `CLOSED`; application status `PENDING`, `APPROVED`, `REJECTED`; channel `EMAIL`, `SMS`.
- **Rationale:** follows decision 2; string storage keeps the database readable and safe against reordering enum constants.

## 4. Documentation file names

- **Date:** 2026-10-30
- **Decision:** the task list is `docs/TASKS.md`, decision records are `docs/decisions.md`, requirements are `docs/requirements.md`; diagrams live in `docs/uml/` with PNGs in `docs/uml/png/`.
- **Rationale:** fixed, English file names so both team members and `CLAUDE.md` refer to the same paths.

## 5. Locale rule: Locale.ROOT and .mvn/jvm.config

- **Date:** 2026-10-30
- **Decision:** always pass `Locale.ROOT` to `toLowerCase`/`toUpperCase` and to `String.format` when the result is compared, stored or parsed. `.mvn/jvm.config` sets `-Duser.language=en -Duser.country=US`.
- **Rationale:** developer machines run with a Turkish locale (`tr_TR`), where `"I".toLowerCase()` gives `"ı"`; this breaks e-mail normalization and enum parsing. The JVM config makes builds and tests behave the same on every machine and in Docker.

## 6. Local note: Windows PostgreSQL conflicts with the Docker db

- **Date:** 2026-10-30
- **Decision:** a PostgreSQL installed on Windows listens on port 5432 and conflicts with the Docker `db` service; stop that Windows service before running `docker compose up -d db mailpit`.
- **Rationale:** otherwise the app connects to the wrong database (or the container cannot bind the port) and Flyway/login fail with confusing errors.

## 7. Approval allowed while a listing is ACTIVE; RESERVED is optional

- **Date:** 2026-10-30
- **Decision:** a vet may approve an application while the listing is ACTIVE; RESERVED is an optional interview step. `complete()` is valid from both ACTIVE and RESERVED and moves the listing to ADOPTED. `acceptsApplications()` is true only in ACTIVE.
- **Rationale:** Y6 `approve()` accepts listings that are ACTIVE or RESERVED; forcing an interview step would add a click without business value.

## 8. adoption_listings.updated_at

- **Date:** 2026-10-30
- **Decision:** `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`; the default fills it on insert, and the service sets it via the injected `Clock` on every update.
- **Rationale:** the Y2 table did not specify a type; this follows the time rule in `CLAUDE.md` (no direct `now()` calls in Java, business timestamps set by services using the Clock).

## 9. CHECK constraints on enum columns

- **Date:** 2026-10-30
- **Decision:** all enum columns have CHECK constraints in `V1__init.sql`: `users.role`, `pets.species`, `pets.gender`, `vaccines.target_species` (`IS NULL OR IN (...)`, NULL = all species), `adoption_listings.status`, `adoption_applications.status` and `otp_codes.channel`. Each constraint lists exactly the values in decision 3.
- **Rationale:** the database rejects invalid values even outside the application (manual SQL, seed scripts, future migrations), so a typo cannot store a value that `@Enumerated(EnumType.STRING)` fails to read back.

## 10. Test database: one shared Testcontainers container as a Spring bean

- **Date:** 2026-10-31
- **Decision:** `AbstractIntegrationTest` (`@SpringBootTest`, profile `test`) imports `TestcontainersConfiguration`, which declares the `postgres:16` `PostgreSQLContainer` as a `@Bean` with `@ServiceConnection`. We do not use `@Testcontainers` + a static `@Container` field. The `test` profile runs Flyway with `classpath:db/migration` only, so no seed data is loaded.
- **Rationale:** with `@Testcontainers`, the JUnit extension stops the container after each test class, while Spring caches and reuses the application context; the next test class would then connect to a stopped database. A container bean lives exactly as long as the context, so all integration tests share one container, and `TestVetclinicApplication` reuses the same configuration.

## 11. One Channel enum in notification.domain

- **Date:** 2026-10-31
- **Decision:** the delivery channel enum is `com.vetclinic.notification.domain.Channel` (`EMAIL`, `SMS`). `auth.domain.OtpCode.channel` uses it, and the notification code in C3 (`NotificationSender`, `NotificationSenderFactory`, `NotificationService`) reuses it instead of declaring its own.
- **Rationale:** `otp_codes.channel` and the notification strategies describe the same concept; one enum keeps the values in one place (matching the CHECK constraint in `V1__init.sql`) and avoids converting between two identical enums. It lives in `notification` because that package owns delivery; `auth` depends on `notification` anyway.

## 12. Demo seed: repeated doses and the "latest dose per vaccine" rule

- **Date:** 2026-10-31
- **Decision:** `V1001__demo_pets_vaccines_adoptions.sql` gives the bird (Kiwi) and the rabbit (Snowball) two Rabies doses, because Rabies is the only catalog vaccine for those species and every owned pet has 2–4 records. The older dose's `next_due_date` is the date the newer dose was given (booster on time). Only the **latest dose of each vaccine** counts for a pet's vaccination status (`docs/TASKS.md` C4 step 3); the same applies to the vet's upcoming/overdue list (Y4 step 4). The reminder query (`findAllByNextDueDateBetween` from today onward) is not affected.
- **Rationale:** a vaccination card is a history; an older dose that was followed by a booster is completed, not overdue. Evaluating every record on its own would show the old Rabies dose as OVERDUE.

## 13. Privacy notice route is /privacy

- **Date:** 2026-10-31
- **Decision:** Privacy notice route is `/privacy` instead of `/kvkk` (English-only rule). The template is `templates/privacy.html`.
- **Rationale:** `CLAUDE.md` requires everything, including URLs, to be in English; `/kvkk` is a Turkish acronym.

## 14. Vaccination record rules

- **Date:** 2026-11-30
- **Decision:**
  - The date given cannot be in the future or before the pet's birth date; the next due date cannot be before the date given.
  - **Blank next due date:** when adding a record it is calculated (date given + repeat interval); when editing it stays blank and means "no further dose".
  - A next due date entered for a single-dose vaccine is a field error.
  - An existing record stays editable after the catalog changes: the species check is skipped while its vaccine is unchanged, and the single-dose check while its vaccine and next due date are unchanged.
  - Changing the next due date clears `reminder_sent_at`. Editing never changes `vet_id`.
  - The latest-dose rule (decision 12) is one JPQL condition, `VaccinationRepository.IS_LATEST_DOSE`, shared by the dashboard count, the vet's timeline and the upcoming list. `VaccinationStatusCalculator.DUE_SOON_DAYS` is public so the upcoming list uses the same 30 days as the badges.
- **Rationale:** a wrong date is reported instead of silently dropped or replaced, old records can always be corrected, and the owner is reminded again when the date moves.

## 15. OTP rate limits are kept in memory

- **Date:** 2026-11-30
- **Decision:** the per-contact limits (60 s between codes, max 5 per hour), the wrong-code lockout and the per-IP limits are kept in an in-memory, thread-safe store (OtpRateLimiter, ConcurrentHashMap with atomic updates), not in the database. Per-IP limits can be turned off by configuration and are disabled in the docker profile.
- **Rationale:** an atomic in-memory store makes the check and the record one step, so parallel requests cannot bypass the limit, and registered and unregistered contacts are limited the same way without a new table or migration. The trade-off: limits reset when the application restarts and do not work across several instances; a shared store (database table or Redis) would be needed for that. In Docker all requests can appear to come from one IP, so per-IP limits there would lock the demo.

## 16. Adoption listing and application rules

- **Date:** 2026-11-30
- **Decision:**
  - `complete()` has no button and no URL. A listing becomes ADOPTED only through application approval (Y6), which also transfers the pet.
  - The buttons on the vet page come from the State object itself (`ListingAction.allowedIn`), so there is no second transition table.
  - A listing is created only for a pet without an owner and without a listing. `publish` and `apply` check again that the pet has no owner, and the pet form rejects a new owner while the listing is DRAFT, ACTIVE or RESERVED.
  - Status changes, edits and applications lock the listing row (`PESSIMISTIC_WRITE`). A second PENDING application on the same listing with the same normalized e-mail **or** phone is rejected; after a rejection the visitor may apply again.
  - After applying, the visitor is redirected to `/adoptions/application-received`, which the existing `/adoptions/*` access rule covers.
  - Closing a listing in Y5 leaves its pending applications PENDING.
- **Follow-up (Y6, done, see decision 18):** closing a listing rejects its pending applications and publishes `ApplicationRejectedEvent` for each of them.
- **Rationale:** a listing must never be ADOPTED without a new owner or public for a pet that has one, and parallel requests must not bypass the checks. The lock does this without a new migration.

## 17. Test coverage with JaCoCo

- **Date:** 2026-12-19
- **Decision:** `jacoco-maven-plugin` 0.8.16 (build plugin only, no runtime dependency; agreed with Yusuf in the review of PR #15). Unit and integration tests write to one `target/jacoco.exec`; `./mvnw verify` writes the HTML report to `target/site/jacoco/index.html`. Surefire and failsafe use `@{argLine}` so the JaCoCo agent and the locale flags are both passed. The build does not fail on a coverage number.
- **Rationale:** NFR-12 asks for 70%+ coverage of the service layer, which needs a measurement. Spring Boot does not manage the JaCoCo version, so it is pinned here; 0.8.16 also supports the newer JDKs that some developer machines run. A coverage gate would make CI fail for reasons unrelated to correctness, so the number is checked in review instead.

## 18. Application approval and ownership transfer

- **Date:** 2026-12-19
- **Decision:**
  - `AdoptionService.approve(listingId, applicationId)` runs in one transaction and locks the listing row first, so two approvals (or an approval and a rejection) on the same listing run one after the other. The application must belong to the listing (otherwise 404) and be PENDING; the listing's `state().complete()` decides whether approval is allowed (ACTIVE or RESERVED, decision 7). The Approve button is shown from the same State check.
  - The new owner is the user with the applicant's e-mail, otherwise the user with the applicant's phone. A match is used as is: its name and contact details are never changed. A VET match stops the approval ("This contact belongs to a staff account."); an inactive OWNER match stops it too ("This owner account is deactivated. Reactivate it first.") and is not reactivated automatically.
  - Without a match a new OWNER is created with the applicant's name and contacts and `kvkk_consent_at` from the Clock. Both contacts are free in this case (neither lookup matched), so no other user's contact is copied. If a parallel request registers one of them first, the unique constraint fails and the whole approval rolls back with a clear message.
  - The approved application and every rejected one get `decided_at` from the Clock. Closing a listing rejects its pending applications as well.
  - `PetAdoptedEvent` is published once and `ApplicationRejectedEvent` once per rejected application, inside the transaction. The listeners use `@TransactionalEventListener(AFTER_COMMIT)`, so a rollback sends nothing (tested in `AdoptionApprovalIT`).
  - URLs: `POST /vet/adoptions/{id}/applications/{applicationId}/approve` and `.../reject`. Both ask for confirmation through `data-confirm` (`static/js/app.js`). After approval the vet is sent to the new owner's page.
- **Rationale:** an existing account is never changed by data a visitor typed, a staff or deactivated account cannot silently receive a pet, and notifications describe only decisions that were really saved.

## 19. Retry for sending e-mail; architecture decision records

- **Date:** 2026-12-20
- **Decision:** `EmailSender` is wrapped in `RetryingNotificationSender` (3 tries, waits of 1 s and 2 s), built in
  `NotificationSenderConfig`; no new dependency. Larger decisions are now also written as architecture decision
  records (Context, Decision, Consequences) in `docs/adr/`.
- **Rationale:** a short mail server outage lost login codes and reminders (quality scenario in
  `docs/architecture.md`). Details and trade-offs: ADR 0004.
