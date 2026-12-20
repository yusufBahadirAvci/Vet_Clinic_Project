# VetClinic – Architecture

> Task: C8 · Diagrams: `docs/uml/c4-context.puml`, `docs/uml/c4-container.puml` · Decisions: `docs/adr/`

## 1. Design brief
**Problem.** A veterinary clinic wants owners to see their pets' vaccination cards online and wants to find
new homes for the animals in its care. Owners visit rarely, so the login must be easy, and the data
(pets, owners, contact details) is personal, so it must be protected.

**Main use cases.** Log in with a one-time code; see my pets and their vaccination cards; manage owners,
pets and vaccinations (veterinarian); browse adoption listings and apply (visitor); approve an application
and move the pet to its new owner; send vaccination reminders. The full list is in `docs/requirements.md`.

**Quality attributes that matter most** (in this order):
1. **Security and privacy:** owners see only their own records; codes, phone numbers and e-mails never
   appear in logs (NFR-01 to NFR-07).
2. **Modifiability:** a new notification channel or listing status is a new class, not a change to many
   classes (NFR-11).
3. **Deployability:** the whole system with demo data starts with one command (NFR-09).
4. **Availability of notifications:** a login code must still arrive when the mail server has a short
   problem (section 6).

## 2. Architectural style
We chose a **layered, modular monolith with in-process events**:
- **Modular (package by feature):** `auth`, `user`, `pet`, `vaccination`, `adoption`, `notification`,
  `common`. Each feature keeps its own `web`, `service`, `domain` and `repository` packages.
- **Layered inside each module:** Controller → Service → Repository. Controllers have no business logic and
  entities never reach the views (CLAUDE.md rule 1).
- **Event-driven where it removes coupling:** the reminder job and the adoption module only publish events
  (`VaccineDueEvent`, `PetAdoptedEvent`, `ApplicationRejectedEvent`). The notification module listens and
  sends the messages after the transaction commits, on background threads.

**What drove the choice:** security and modifiability are easier to check in one code base with clear
layers; one deployable keeps deployability simple; events keep the notification module separate from the
modules that cause the messages.
**What we gave up:** modules cannot be deployed or scaled separately, all modules share one database and
one technology, and an error that crashes the process takes down the whole site (ADR 0003).

## 3. Domain model and bounded contexts
The main entities are `User` (role `VET` or `OWNER`), `Pet`, `Vaccine`, `Vaccination`, `AdoptionListing`,
`AdoptionApplication`, `OtpCode` and `SmsOutboxMessage` (see `docs/uml/class-domain.puml` and `er.puml`).
We see four bounded contexts:

| Context | Packages | Language inside the context |
|---|---|---|
| Identity and access | `auth`, `user` | user, role, one-time code, contact, session |
| Clinic care | `pet`, `vaccination` | pet, owner, vaccine, dose, next due date, vaccination card |
| Adoption | `adoption` | listing, listing status, application, approval, transfer |
| Notification (supporting) | `notification` | channel, message, sender, outbox |

**Boundaries.** Adoption and clinic care share the `User` and `Pet` entities (a small shared kernel),
because approving an application must change the pet's owner in the same transaction. Notification has no
shared entities with the others: it is reached only through `NotificationService` and the events above.
In adoption, "applicant" is not a user yet; the applicant becomes an `OWNER` only when the application is
approved (decision 18).

## 4. Service decomposition
VetClinic is **one service**. Splitting it would not help:
- The adoption approval changes users, pets, listings and applications at once and must be all or nothing.
  Today this is one transaction with a row lock on the listing; across services it would need a saga.
- Traffic is small, so there is nothing to scale separately, and the team is two people.
- The only external system is the mail server, and it is already isolated behind the notification module.

If the system grew, the notification module would be split off first (ADR 0003).

## 5. Resilience
The only call to an external system is sending e-mail over SMTP (SMS is stored in the database for now).
| Pattern | Where | What it protects against |
|---|---|---|
| Timeout | `spring.mail.properties.mail.smtp.*timeout: 5000` | A mail server that does not answer holding a thread for minutes |
| Bulkhead | separate thread pools for e-mail and SMS (`NotificationExecutorConfig`) | A stuck mail server delaying SMS |
| Send after commit, in the background | `AsyncNotificationDispatcher` | A slow or failed send changing the web response or rolling back the data |
| Retry with backoff | `RetryingNotificationSender` (3 tries, waits of 1 s and 2 s) | A short mail server outage losing a login code or a reminder |
| Give back on failure | `VaccineReminderListener` releases the reminder | A failed reminder being marked as sent |

We did not add a circuit breaker: there is one external system, it is only called from background
threads with a limited queue, and it would need a new library.

**Consistency trade-off.** The approval itself is strongly consistent (one transaction, row lock), but the
messages about it are sent after the commit and may arrive a little later or, in a long outage, not at all.
We accepted this: the data must never be half changed, but a late e-mail is not harmful.

## 6. Quality attribute scenario and the refactor it caused
| Part | Value |
|---|---|
| Source | The mail server |
| Stimulus | It is unavailable for a few seconds (for example while it restarts) |
| Artifact | Notification module, e-mail channel |
| Environment | Normal operation; a user has just asked for a login code |
| Response | The code still arrives without the user doing anything; the page is not slower |
| Response measure | Delivered when the outage is shorter than about 3 seconds; web response time unchanged; no full address in the logs |

**Evaluation of the design before C8.** Reading `AsyncNotificationDispatcher` and `EmailSender` showed
that each e-mail was tried **once**. The page was not affected (the send runs after the commit on its own
thread), but the message was lost: the user had to wait for the 60 second cooldown and press
"Send a new code", and a reminder was only tried again on the next daily run. The scenario failed.

**Refactor.** We added `RetryingNotificationSender` (ADR 0004). Before, `EmailSender` was the Spring
bean that the factory returned for `EMAIL`. Adding retries there would have mixed two jobs, building and
sending an e-mail and deciding when to try again, in one class. After the refactor `EmailSender` is
unchanged apart from no longer being a bean, and `NotificationSenderConfig` wraps it:

```java
// before: EmailSender was annotated with @Component and registered directly
@Component
public class EmailSender implements NotificationSender { ... }

// after: the decorator adds the retry; EmailSender's code stays the same
@Bean
public NotificationSender emailNotificationSender(JavaMailSender mailSender, ...) {
    return new RetryingNotificationSender(new EmailSender(mailSender), maxAttempts,
            Duration.ofMillis(initialDelayMs), multiplier, Sleeper.THREAD_SLEEP);
}
```

This follows the open/closed principle (new behaviour by adding a class) and the single responsibility
principle (each class has one reason to change). `RetryingNotificationSenderTest` shows the scenario:
two failed tries followed by a successful one deliver the message after waits of 1 s and 2 s.
**Limits:** an outage longer than the retries still loses the message (ADR 0004, consequences).
