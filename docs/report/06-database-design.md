# 6. Database design and normalization

> Author: Yusuf (Y7) · Related: `docs/requirements.md` (NFR-10), `docs/uml/er.puml`, `src/main/resources/db/migration/V1__init.sql`, `docs/decisions.md` (decisions 3, 8, 9, 12)

![ER diagram](../uml/png/er.png)

## 6.1 Problem

The clinic keeps users, pets, a vaccine catalog, vaccination records, adoption listings and applications, login codes
and mock SMS messages. All of this has to stay consistent if a request fails halfway, if two requests run at the
same time, or if someone writes SQL by hand (seed scripts, later migrations). The rules should therefore live in
the database as well as in Java.

## 6.2 Tables

The whole schema is one migration, `V1__init.sql` (PostgreSQL 16). Every table has a `BIGSERIAL` surrogate primary key.

| Table | Purpose | Foreign keys | Unique keys |
|---|---|---|---|
| `users` | Veterinarians and pet owners (one table, `role` column) | – | `users_email_uq (email)`, `users_phone_uq (phone)` |
| `pets` | A pet; `owner_id NULL` = no owner (adoption) | `owner_id → users` | `pets_microchip_no_uq (microchip_no)` |
| `vaccines` | Vaccine catalog | – | `vaccines_name_uq (name)` |
| `vaccinations` | One dose given to a pet | `pet_id → pets`, `vaccine_id → vaccines`, `vet_id → users` | – |
| `adoption_listings` | Listing of an ownerless pet | `pet_id → pets`, `created_by → users` | `adoption_listings_pet_id_uq (pet_id)` |
| `adoption_applications` | A visitor's application | `listing_id → adoption_listings` | – |
| `otp_codes` | Hashed one-time login codes | `user_id → users` | – |
| `sms_outbox` | Messages "sent" by the mock SMS sender | – | – |

Notes on the keys:

- **E-mail and phone are each unique but each optional.** PostgreSQL allows many `NULL`s in a unique column, so an
  owner may have only a phone or only an e-mail. The same contact can never belong to two users (FR-12), and adoption
  approval relies on this when it looks up the applicant (chapter 7).
- **`adoption_listings.pet_id` is unique**, so a pet has at most one listing in its lifetime. JPA maps it as `@OneToOne`. If two
  veterinarians create a listing for the same pet at the same time, the second insert fails and the service reports
  "already listed".
- All foreign keys use the default `ON DELETE NO ACTION`. A referenced row cannot be deleted. Owners are deactivated
  (`active = false`) instead; only vaccination records are deleted, and nothing references them.
- **Indexes** exist for the two hot queries: `vaccinations_next_due_date_idx` (reminder job and upcoming list) and
  `otp_codes_destination_created_at_idx` (latest code for a contact).

## 6.3 CHECK constraints

Enums are stored as `VARCHAR` with `@Enumerated(EnumType.STRING)` (decision 3). A CHECK constraint lists exactly the
allowed values (decision 9), so a typo in a seed script or a manual `UPDATE` cannot store a value that Hibernate
fails to read back.

| Constraint | Rule |
|---|---|
| `users_role_chk` | `role IN ('VET','OWNER')` |
| `users_contact_chk` | `email IS NOT NULL OR phone IS NOT NULL` – a user is always reachable |
| `pets_species_chk` | `species IN ('CAT','DOG','BIRD','RABBIT','OTHER')` |
| `pets_gender_chk` | `gender IN ('MALE','FEMALE','UNKNOWN')` |
| `vaccines_target_species_chk` | `target_species IS NULL OR target_species IN (...)` – `NULL` means "all species" |
| `adoption_listings_status_chk` | `status IN ('DRAFT','ACTIVE','RESERVED','ADOPTED','CLOSED')` |
| `adoption_applications_contact_chk` | `applicant_email IS NOT NULL OR applicant_phone IS NOT NULL` |
| `adoption_applications_status_chk` | `status IN ('PENDING','APPROVED','REJECTED')` |
| `otp_codes_channel_chk` | `channel IN ('EMAIL','SMS')` |

Rules that need other rows (for example "the date given is not before the pet's birth date", decision 14, or "one
pending application per contact and listing", decision 16) are checked in the services. Some of them are also
protected by a row lock (chapter 7).

## 6.4 Timestamps and contact format

- `created_at` is filled by `DEFAULT now()`. Entities map it with `insertable = false, updatable = false` and
  `@Generated`, so Java never sets it.
- Business timestamps (`kvkk_consent_at`, `decided_at`, `reminder_sent_at`, `expires_at`, `used_at`) and
  `adoption_listings.updated_at` on updates (decision 8) are set by services from the injected `Clock` (zone
  `Europe/Istanbul`), so tests can fix the time.
- All times are `TIMESTAMPTZ`, so an instant means the same thing whatever the server's time zone is.
- E-mails are stored in lower case and phones as `+905321234567`, always normalized by `ContactNormalizer`. The unique
  constraints only work because every writer stores the same form.

## 6.5 Normalization to 3NF

- **1NF:** every column holds one atomic value. There are no lists in a column: each vaccination dose is its own row
  in `vaccinations` instead of a "doses" text field on `pets`, and each application is its own row.
- **2NF:** every table has a single-column surrogate key, so no attribute can depend on only part of a key.
- **3NF:** no non-key column depends on another non-key column. Facts about a vaccine (name, target species, repeat
  interval) are only in `vaccines`; a dose refers to it by `vaccine_id` and does not copy the name. A pet's owner
  is a foreign key, not a copied name. A user's role is one column on `users`, not separate vet and owner tables.
- **Derived values are not stored.** A pet's age is calculated from `birth_date` (`AgeFormatter`). The vaccination
  status (OVERDUE / DUE SOON / OK) is calculated from `next_due_date` and today (`VaccinationStatusCalculator`). The
  dashboard counts are queries.

Three columns look like duplicates but are deliberate:

| Column | Why it is not a 3NF violation |
|---|---|
| `vaccinations.next_due_date` | Not a pure function of `administered_at + repeat_interval_days`. The vet may enter another date, or leave it blank for "no further dose" (decision 14), and the catalog interval can change later. It is a fact recorded about this dose. |
| `adoption_applications.applicant_name / _email / _phone` | The applicant is a visitor, not a user. The row records what the visitor typed at that moment. A user row is created or matched only when the application is approved (chapter 7), and that user's details are never overwritten by the application. |
| `otp_codes.destination` | Where this code was actually sent. If the user's contact changes later, the record still says where the code went, and the rate limit per destination keeps working. |

## 6.6 Why Flyway

- **One source of truth.** `spring.jpa.hibernate.ddl-auto=validate`: Hibernate only checks that the entities match the
  schema and never changes it. Every change is a versioned SQL file in `db/migration`.
- **Never edit a merged migration.** Flyway stores a checksum for every applied file and refuses to start if a file
  changed, so both developers, CI and Docker always end up with the same schema. A change means a new `V{n}__*.sql`.
- **Schema and demo data are separate.** The demo data is in `db/seed` (`V1000__demo_data.sql`,
  `V1001__demo_pets_vaccines_adoptions.sql`). Only the `dev` and `docker` profiles add that location; the `test`
  profile and a real deployment use `db/migration` only. The high version numbers keep the seed after any future
  schema migration. `V1001` ends with a check that fails the migration if a lookup silently dropped rows.
- **Seed dates are relative.** The seed uses `CURRENT_DATE` and `now()`, so "overdue" and "due within 7 days" are true
  on any day the database is created (decision 12).

## 6.7 Tests

`FlywayMigrationTest` (schema migrations are applied on a clean PostgreSQL 16 and the seed is not; the applied
migrations match the files on the classpath; Hibernate validation passed). The repository tests on Testcontainers
check the constraints directly: `UserRepositoryTest`, `AdoptionListingRepositoryTest` (a second listing for the same
pet is rejected; `updated_at` is filled on insert), `AdoptionApplicationRepositoryTest` (an application without e-mail
and phone is rejected), `VaccinationRepositoryTest`, `OtpCodeRepositoryTest`. `DataIntegrityLoggingIT` checks that a
unique-key violation does not write the duplicate contact to the log.
