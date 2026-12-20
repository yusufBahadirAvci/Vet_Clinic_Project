# Project report: Software Design and Architecture

Copy this file (and this whole `reports/` folder) into your own project repository at
`<your-repo>/reports/README.md`, and fill it out as your project progresses. Replace each
`--- answer here ---` placeholder with your actual answer: don't rename headings or remove
questions, since this file may be scraped/validated automatically.

For any question asking for a screenshot or diagram, save the image under `reports/figures/` and
reference it as:

```markdown
![description](figures/<image>.png)
```

## Overall project checklist

This checklist is *exhaustive*: nobody is expected to check every box. See the module-tagged
checklist on the [Projects page](../pages/projects.md) for the full list; this is a condensed
version for quick reference while filling out the report.

* [x] Repository scaffolded, SOLID refactor documented, patterns applied (M1-M4, Sprint A)
* [x] Architectural style chosen and justified (M5)
* [x] Domain model and service decomposition documented (M6, M7)
* [x] Resilience patterns applied to at least one call (M8)
* [x] Architecture Decision Records written (M9)
* [x] Quality attribute evaluated and a refactor made in response (M10)
* [x] Report filled out and submitted (Sprint B)

## Group information

### Question 1: Group members

> List the group number and the student/member ID for each team member.

We were not given a group number.

| Name | Student ID |
|---|---|
| Ceylin Küçük | 240504021 |
| Yusuf Bahadır Avcı | 240504901 |

### Question 2: Third-party frameworks

> Did you use any open-source frameworks or libraries not covered in the course? Which ones, and
> how did they help?
>
> _Recommended length: 0-200 words._

We used the Java track:

- **Spring Boot 4.1** (web, security, JPA, mail, validation). Its dependency injection made Strategy and Factory easy to wire.
- **Thymeleaf and Bootstrap 5** for server side pages, **PostgreSQL 16 and Flyway** for numbered schema migrations.
- **Testcontainers** for a real PostgreSQL in tests and **Mailpit**, a fake mail server for the demo.
- **JaCoCo** for coverage, **Lombok** for less boilerplate and **PlantUML** for diagrams.

## Structure and design principles (Modules 1-2)

### Question 3: Package structure

> How is your codebase organized into packages/modules? What was the reasoning behind that
> structure?
>
> _Recommended length: 100-200 words._

The code is organized **by feature**, and each feature is **layered** inside:

```
com.vetclinic
├── auth          one-time code login, SecurityConfig, current user
├── user          users (vets and owners), owner management
├── pet           pets, owner portal, PetProfileFacade
├── vaccination   vaccine catalog, vaccination records, reminder job
├── adoption      listings (State pattern), applications, approval
├── notification  senders (Strategy, Factory, Decorator), listeners
└── common        contact normalizer, log masker, error handling
```

Each feature has `web`, `service`, `domain` and `repository` packages. The rule is Controller → Service → Repository, controllers have no business logic and entities never go to the views. We chose this because we were two people working at the same time. Each of us mostly worked in our own folders, so we had few merge conflicts.

### Question 4: SOLID in practice

> Describe one place where you deliberately applied a SOLID principle (or refactored toward one).
> Include a short before/after comparison.
>
> _Recommended length: 150-300 words._

**Open/closed principle in the notification layer.** All senders implement `NotificationSender` and `NotificationSenderFactory` picks one by channel, so a real SMS provider later is one new class. We used it again in a real refactor (task C8), when we wanted failed e-mails to be tried again.

**Before:** `EmailSender (@Component) -> NotificationSenderFactory`

The easy way was a retry loop inside `EmailSender`. Then the class would have two reasons to change (how to send an e-mail and when to retry). That breaks single responsibility, and every new sender would need its own loop.

**After:** `NotificationSenderConfig` builds `RetryingNotificationSender(EmailSender) -> NotificationSenderFactory`

`RetryingNotificationSender` implements `NotificationSender` and wraps another sender. `EmailSender` did not change, we only removed its `@Component`. New behaviour came from a new class, not from editing an old one.

## Design patterns (Modules 3-4)

### Question 5: Creational or structural patterns

> Which creational or structural patterns did you use, and what problem did each one solve in
> your system? If you considered one and decided against it, say why.
>
> _Recommended length: 150-300 words._

- **Factory** (creational): `NotificationSenderFactory` gets every `NotificationSender` from Spring and builds a map from channel to sender. Callers just ask for `EMAIL` or `SMS`.
- **Facade** (structural): `PetProfileFacade` builds the whole pet page with one call (pet, vaccinations, vaccination status and age text), so the controller doesn't need to know four services.
- **Decorator** (structural): `RetryingNotificationSender` wraps a sender and adds retries (Question 11). It has the same interface as the thing it wraps, so the factory and the callers didn't change.

![Notification layer with Strategy, Factory and Decorator](figures/class-notification.png)

### Question 6: Behavioral patterns

> Which behavioral patterns did you use, and what problem did each one solve?
>
> _Recommended length: 150-300 words._

- **Strategy:** `EmailSender` and `MockSmsSender` deliver the same message in two ways. `NotificationService` sends e-mail if the user has an address, otherwise SMS. SMS is mock because real SMS in Turkey is paid and needs an approved sender name.
- **State:** a listing is Draft, Active, Reserved, Adopted or Closed. Each state is its own class and allows only its own moves. A wrong move, like approving on a closed listing, throws `IllegalStateTransitionException`. There are no long if/else chains.
- **Observer:** the reminder job publishes `VaccineDueEvent`, and adoption publishes `PetAdoptedEvent` and `ApplicationRejectedEvent`. Listeners in the notification module decide what to send. Adoption messages go out only after commit, so a rollback never sends a wrong e-mail.

![Adoption listing states](figures/adoption-state.png)

## Architectural style (Module 5)

### Question 7: Architectural style

> Which architectural style did you choose (layered, event-driven, microservices, or another)?
> What quality attributes drove that choice, and what did you give up to get them?
>
> _Recommended length: 200-300 words._

We chose a **layered, modular monolith with in-process events**: one Spring Boot application with one database, split into layered feature modules (Question 3) that sometimes talk through events (Question 6). The quality attributes behind it, in order:

1. **Security and privacy.** Owners see only their own pets, codes are hashed and logs have no phone numbers or e-mails. In one code base these rules are easier to check.
2. **Modifiability.** A new channel or listing status is one new class.
3. **Deployability.** `docker compose up --build` starts everything with demo data on any laptop.
4. **Availability of notifications.** Sending happens in the background after commit, so a slow mail server never blocks a page.

**What we gave up:** modules can't be deployed or scaled alone, everything shares one database and one technology, and a crash takes the whole site down. For a small clinic and a team of two we think this is the right trade (ADR 0003).

## Domain-driven design (Module 6)

### Question 8: Domain model

> Describe your domain model. Did you identify more than one bounded context? If yes, what is the
> boundary between them?
>
> _Recommended length: 150-300 words._

The main entities are `User` (role `VET` or `OWNER`), `Pet`, `Vaccine`, `Vaccination`, `AdoptionListing`, `AdoptionApplication`, `OtpCode` and `SmsOutboxMessage`. Only ownerless pets can be listed for adoption. We store the birth date, not the age. We found four bounded contexts:

| Context | Packages | Words used inside it |
|---|---|---|
| Identity and access | `auth`, `user` | user, role, one-time code, session |
| Clinic care | `pet`, `vaccination` | pet, owner, vaccine, dose, next due date |
| Adoption | `adoption` | listing, status, application, approval |
| Notification (supporting) | `notification` | channel, message, sender, outbox |

**Boundaries.** Adoption and clinic care share `User` and `Pet` (a small shared kernel), because approval must change the pet's owner in the same transaction. Notification shares no entities and is reached only through `NotificationService` and events. An adoption "applicant" becomes an `OWNER` user only after approval.

## Microservices (Module 7)

### Question 9: Service decomposition

> Is your system one service or several? If several, how did you decide the boundaries? If one,
> explain why splitting it further would not have helped.
>
> _Recommended length: 150-300 words._

VetClinic is **one service**, on purpose (ADR 0003):

- **Approval must be all or nothing.** It finds or creates the owner, moves the pet, marks the listing adopted and rejects the other applications in one transaction with a row lock. Across services it would need a saga.
- **Nothing needs to scale alone.** A clinic has little traffic.
- **Team size.** For two students more services would only mean more deployments and monitoring.

We kept the borders clean, so notification could be split out first later.

### Question 10: API design

> How do your services (or your service and its clients) communicate? Describe the API contract
> for at least one endpoint.
>
> _Recommended length: 100-200 words._

The client is the browser. Pages are rendered on the server and the browser sends HTML forms over HTTP with a CSRF token and a session cookie. `/vet/**` is only for vets and `/my/**` only for owners.

**Contract: apply for adoption.** `POST /adoptions/{id}/apply`, open to everyone, `{id}` is a listing number.

- Fields: `fullName` (required, max 100), `email` (max 254), `phone` (max 30, saved as `+905...`), `message` (max 2000), `kvkkConsent` (must be true). At least one of `email` or `phone` is required.
- **Success:** redirect to `/adoptions/application-received`. **Invalid form:** the same page with errors. **Rule broken** (listing not active or already applied): back to the listing with a message.

## Distributed systems and resilience (Module 8)

### Question 11: Resilience patterns

> Where did you apply a retry, timeout, or circuit breaker? What failure was it protecting
> against?
>
> _Recommended length: 100-200 words._

Our only call to an outside system is sending e-mail over SMTP:

| Pattern | Where | Protects against |
|---|---|---|
| **Retry with backoff** | `RetryingNotificationSender`, 3 tries, waits of 1 s and 2 s | a short mail outage losing a code or reminder |
| **Timeout** | SMTP connection, read and write timeouts = 5000 ms | a silent mail server holding a thread |
| Bulkhead | separate thread pools for e-mail and SMS | a stuck mail server delaying SMS |
| Send after commit | `AsyncNotificationDispatcher` | a failed send rolling back data |

We did not add a circuit breaker, because there is only one outside system and it is called only from background threads.

### Question 12: Consistency trade-offs

> Did any part of your system have to choose between consistency and availability? How did you
> resolve it?
>
> _Recommended length: 0-200 words. Skip if not applicable._

Yes, in adoption approval. The data change is **strongly consistent**: one transaction that locks the listing row first, so two vets approving at once run one after the other. The e-mails and SMS about the result are sent **after** commit in the background, so they can be late, and in a long mail outage lost. Half changed data would be a real problem, a late e-mail is not.

## Architecture documentation (Module 9)

### Question 13: Architecture Decision Records

> Include at least one Architecture Decision Record (context, decision, consequences) for a real
> trade-off your group made.

We wrote four ADRs in `docs/adr/`: passwordless login (0001), sessions instead of JWT (0002), one deployable instead of microservices (0003) and the retry decorator (0004). Smaller decisions are in `docs/decisions.md` (19 entries).

**ADR 0004: Retry decorator for sending e-mail** (Accepted, 2026-12-20)

**Context.** Login codes, reminders and adoption results go out by e-mail. Each message was tried only once, so a few seconds of mail server downtime lost it.

**Decision.** Add `RetryingNotificationSender`, a decorator that tries a failed send up to 3 times, waiting 1 s and 2 s. We wrote the loop ourselves instead of adding Spring Retry, because the logic is about thirty lines.

**Consequences.** Good: short outages no longer lose messages, `EmailSender` did not change and the retry is tested without real waiting. Bad: in the worst case one e-mail keeps a thread busy for about 18 seconds (3 × 5 s + 3 s). A long outage still loses the message.

### Question 14: Architecture diagram

> Include a C4-style (or equivalent) diagram of your overall system architecture and explain the
> steps in it.
>
> _Recommended length: 200-400 words + diagram._

The first diagram is C4 level 1 (system context) and the second is level 2 (containers).

![C4 system context diagram](figures/c4-context.png)

![C4 container diagram](figures/c4-container.png)

Visitors, owners and vets use VetClinic in the browser. It sends e-mails through a mail server (Mailpit in the demo). SMS messages are saved in the database and shown on an outbox page. The steps of a login:

1. In the browser the user enters an e-mail or phone. The **web application** makes a 6 digit code, saves only its BCrypt hash in the **database** and commits.
2. After commit the **notification threads** send the e-mail to the **mail server** (retry after 1 s and 2 s), so the page answers right away. An SMS goes to the `sms_outbox` table.
3. The user types the code. The app checks the hash and the limits (5 minutes, 5 wrong tries), renews the session ID and sends a vet to `/vet` and an owner to `/my/pets`.

The **reminder job** runs in the same process every day at 09:00 and publishes `VaccineDueEvent` for doses due in 7 days.

## Quality evaluation and refactoring (Module 10)

### Question 15: Quality attribute scenario

> State one quality attribute scenario you evaluated your design against (for example: "the
> system should handle a 10x traffic spike without manual intervention"). What did the evaluation
> find?
>
> _Recommended length: 150-300 words._

**Scenario (availability):** "If the mail server is down for a few seconds, a user who asks for a login code should still get it without doing anything, and the page should not get slower."

| Part | Value |
|---|---|
| Source / Stimulus | the mail server is down for a few seconds |
| Artifact / Environment | e-mail channel, a user just asked for a login code |
| Response | the code still arrives, the page is not slower |
| Measure | delivered when the outage is under about 3 seconds, page time unchanged |

**What the evaluation found.** We read `AsyncNotificationDispatcher` and `EmailSender` against it. Half passed: the send runs after commit on its own thread, so the page never waits. But each e-mail was tried **only once**. A failed send was lost, and the user had to wait 60 seconds and ask again. So the delivery part **failed**.

### Question 16: Refactor driven by the evaluation

> Describe a refactor you made as a direct result of that evaluation.
>
> _Recommended length: 100-200 words._

We added **`RetryingNotificationSender`**, a Decorator (task C8, ADR 0004). It wraps `EmailSender` and tries a failed send up to 3 times with waits of 1 s and 2 s. The factory and the e-mail code did not change (Question 4). We added 9 tests, and the test "two failures then success" is the scenario itself. Now an outage under about 3 seconds no longer loses the message, and all 670 tests pass.

## Overall discussion

### Question 17: Struggles

> What were the biggest struggles in the project, and how did you address them?
>
> _Recommended length: 200-400 words._

- **Turkish locale.** On our computers `"I".toLowerCase()` gives `"ı"`, which broke e-mail normalization. We now use `Locale.ROOT` everywhere.
- **Personal data in logs.** Mail libraries put full addresses in errors. We mask them with `LogMasker` and test the logs.
- **Two approvals at once.** Two vets could approve the same listing together. One transaction that locks the listing row first fixed it.
- **Rate limits in Docker.** Every request looked like the same address, so the per address limit locked everyone out. We turned off only that limit in Docker.
- **Working in parallel.** We wrote the shared method signatures in `CLAUDE.md` first and opened small early PRs, so we didn't wait for each other.

### Question 18: Contributions and AI tool usage

> State each team member's individual contributions. Additionally, state if/how you used
> generative AI tools (ChatGPT, Copilot, etc.) in the project.
>
> _Recommended length: 50-300 words._

We built the project together and reviewed each other's PRs. The tasks are in `docs/TASKS.md`:

**Ceylin Küçük:** UML diagrams, security and CI, notification layer and code login, owner portal and vaccination card, reminders, tests, README, retry decorator, C4 diagrams and ADRs.

**Yusuf Bahadır Avcı:** ER and state diagrams, database schema and seed data, Docker, vet panel, vaccine catalog and records, adoption listings with the State pattern, approval and ownership transfer, UI polish.

**AI tools.** We both used **Claude Code** in IntelliJ. For each task we checked its plan first, then let it write code. We read the code, ran `./mvnw verify` and tested by hand before each PR. All decisions and the final review were ours.

### Question 19: Extras

> Did you implement anything not covered by the questions above? What, and why?
>
> _Recommended length: 0-200 words._

- **Passwordless login** with hashed codes, 5 minute expiry and attempt and rate limits.
- **Mock SMS outbox** page, so phone login works in the demo for free.
- **KVKK consent**, a printable vaccination card, 670 tests and CI on every push and PR.
