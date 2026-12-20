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

We used the Java track, so most of our tools are from the Java world:

- **Spring Boot 4.1** (web, security, data JPA, mail, validation). It gave us dependency injection, so patterns like Strategy and Factory were easy to wire.
- **Thymeleaf and Bootstrap 5** for server side pages that also work on a phone.
- **PostgreSQL 16 and Flyway**. Every schema change is a numbered migration, so both of us always had the same database.
- **Testcontainers** starts a real PostgreSQL in Docker for the integration tests.
- **Mailpit** is a fake mail server. We can read the login codes in the browser during the demo.
- **JaCoCo** for test coverage, **Lombok** to cut boilerplate, **PlantUML** for all diagrams.

We did not add Spring Retry or Resilience4j. Our retry logic is small, so we wrote it ourselves (Question 11).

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

Inside a feature there are `web` (controllers, forms), `service`, `domain` (entities) and `repository` packages. The rule is Controller → Service → Repository, controllers have no business logic and entities never go to the views.

We chose this because we were two people working at the same time. With feature packages each of us mostly worked in our own folders, so we had few merge conflicts. When you open `adoption`, you see everything about adoption in one place. Shared helpers are in `common`, and the method signatures between our parts were written down in `CLAUDE.md` before we started coding.

### Question 4: SOLID in practice

> Describe one place where you deliberately applied a SOLID principle (or refactored toward one).
> Include a short before/after comparison.
>
> _Recommended length: 150-300 words._

**Open/closed principle in the notification layer.** Login codes, reminders and adoption results are sent by e-mail or SMS. All senders implement one interface, `NotificationSender`, and `NotificationSenderFactory` picks one by channel. Adding a real SMS provider later is one new class, nothing else changes.

We used the same principle again in a real refactor (task C8). We wanted failed e-mails to be tried again (Questions 15 and 16).

**Before:**

```
EmailSender (@Component)  ->  NotificationSenderFactory
```

`EmailSender` was the bean for the `EMAIL` channel. The easy way would have been a retry loop inside `EmailSender`. Then the class would have two reasons to change, how to build and send an e-mail and when to try again. That breaks the single responsibility principle, and every new sender would need its own copy of the loop.

**After:**

```
NotificationSenderConfig builds:
RetryingNotificationSender( EmailSender )  ->  NotificationSenderFactory
```

We added a new class, `RetryingNotificationSender`. It implements `NotificationSender` and wraps another sender. The sending code in `EmailSender` did not change at all, we only removed its `@Component` so that the wrapped version is the one Spring uses. New behaviour came from a new class, not from editing an old one, and the same wrapper can be used for an SMS provider later.

## Design patterns (Modules 3-4)

### Question 5: Creational or structural patterns

> Which creational or structural patterns did you use, and what problem did each one solve in
> your system? If you considered one and decided against it, say why.
>
> _Recommended length: 150-300 words._

- **Factory** (creational): `NotificationSenderFactory` gets every `NotificationSender` from Spring and builds a map from channel to sender. Callers just ask for `EMAIL` or `SMS`. If two senders claim the same channel, the app fails at startup, so the mistake can't go unnoticed.
- **Facade** (structural): `PetProfileFacade` builds the whole pet page with one call. It loads the pet, its vaccinations, the vaccination status and the age text. The controller stays very thin and doesn't need to know four services.
- **Decorator** (structural): `RetryingNotificationSender` wraps a sender and adds retries (Question 11). It has the same interface as the thing it wraps, so the factory and the callers didn't change.

![Notification layer with Strategy, Factory and Decorator](figures/class-notification.png)

### Question 6: Behavioral patterns

> Which behavioral patterns did you use, and what problem did each one solve?
>
> _Recommended length: 150-300 words._

- **Strategy:** `EmailSender` and `MockSmsSender` are two ways to deliver the same message. `NotificationService` sends e-mail if the user has an address, otherwise SMS. The SMS is "mock" because real SMS in Turkey is paid and needs an approved sender name. With Strategy, a real provider is one more class.
- **State:** an adoption listing can be Draft, Active, Reserved, Adopted or Closed. Each state is its own class (`DraftState`, `ActiveState` and so on) and allows only its own moves. A wrong move, for example approving an application on a closed listing, throws `IllegalStateTransitionException`. There are no long if/else chains on the status, and the page only shows the buttons the current state allows.
- **Observer:** the reminder job only says "this dose is due" by publishing `VaccineDueEvent`. The adoption module publishes `PetAdoptedEvent` and `ApplicationRejectedEvent`. Listeners in the notification module decide what to send. Adoption messages are sent only after the transaction commits, so a rollback never sends a wrong e-mail.

![Adoption listing states](figures/adoption-state.png)

## Architectural style (Module 5)

### Question 7: Architectural style

> Which architectural style did you choose (layered, event-driven, microservices, or another)?
> What quality attributes drove that choice, and what did you give up to get them?
>
> _Recommended length: 200-300 words._

We chose a **layered, modular monolith with in-process events**. It is one Spring Boot application with one database. Inside, the code is split into feature modules (Question 3), each module is layered, and some modules talk through events (Question 6).

The quality attributes that drove this choice, in order:

1. **Security and privacy.** Owners must only see their own pets, codes are hashed, and logs must not contain phone numbers or e-mails. In one code base with clear layers these rules are easier to check and test. For example every owner query has an ownership check, and another owner's pet gives 404, not 403.
2. **Modifiability.** A new notification channel or a new listing status should be one new class. Feature modules and patterns give us that.
3. **Deployability.** The whole system with demo data starts with `docker compose up --build`. One app, one database and Mailpit are easy to run on any laptop.
4. **Availability of notifications.** Sending happens in the background after commit, so a slow mail server never blocks a page.

**What we gave up:** modules can't be deployed or scaled on their own, everything shares one database and one technology, and if the process crashes the whole site is down. The module borders are kept by code review, not by the network. For a clinic with little traffic and a team of two, we think this is the right trade. More detail is in `docs/architecture.md` and ADR 0003.

## Domain-driven design (Module 6)

### Question 8: Domain model

> Describe your domain model. Did you identify more than one bounded context? If yes, what is the
> boundary between them?
>
> _Recommended length: 150-300 words._

The main entities are `User` (role `VET` or `OWNER`), `Pet`, `Vaccine`, `Vaccination`, `AdoptionListing`, `AdoptionApplication`, `OtpCode` and `SmsOutboxMessage`. A pet can have an owner or be ownerless. Only ownerless pets can be listed for adoption. Age is never stored, we store the birth date and calculate the age when we show it.

We found four bounded contexts:

| Context | Packages | Words used inside it |
|---|---|---|
| Identity and access | `auth`, `user` | user, role, one-time code, contact, session |
| Clinic care | `pet`, `vaccination` | pet, owner, vaccine, dose, next due date, vaccination card |
| Adoption | `adoption` | listing, status, application, approval, transfer |
| Notification (supporting) | `notification` | channel, message, sender, outbox |

**Boundaries.** Adoption and clinic care share `User` and `Pet` (a small shared kernel). We accepted this because approving an application must change the pet's owner in the same transaction. Notification shares no entities with the others. It is reached only through `NotificationService` and events. A word can mean different things in different contexts. In adoption an "applicant" is just a name and a contact, and becomes an `OWNER` user only when the application is approved.

![Domain classes](figures/class-domain.png)

## Microservices (Module 7)

### Question 9: Service decomposition

> Is your system one service or several? If several, how did you decide the boundaries? If one,
> explain why splitting it further would not have helped.
>
> _Recommended length: 150-300 words._

VetClinic is **one service**. We decided this on purpose (ADR 0003), splitting would not have helped:

- **The approval must be all or nothing.** When a vet approves an application, the system finds or creates the owner, moves the pet, marks the listing as adopted and rejects the other applications. Today this is one database transaction with a row lock on the listing. Across services it would need a saga with undo steps, which is a lot of work and new ways to fail.
- **Nothing needs to scale on its own.** A clinic has little traffic.
- **Team size.** Two students in twelve weeks. Several services would mean more deployments, more network calls and more things to monitor, without any gain for the user.
- **The only outside system is already isolated.** The mail server is used only by the notification module.

We still kept the borders clean, so the system could be split later. The notification module is the first candidate. It already works in the background after commit and is reached only through events and one service class.

### Question 10: API design

> How do your services (or your service and its clients) communicate? Describe the API contract
> for at least one endpoint.
>
> _Recommended length: 100-200 words._

The client is the browser. Pages are rendered on the server, and the browser sends HTML forms over HTTP. Every form has a CSRF token, logged in users have a session cookie, and `/vet/**` is only for vets, `/my/**` only for owners. Inside the app, modules call each other's services or publish events.

**Contract: apply for adoption**

- `POST /adoptions/{id}/apply`, open to everyone, `{id}` is a listing number (up to 18 digits).
- Form fields:
  - `fullName`: required, at most 100 characters
  - `email`: optional, at most 254 characters
  - `phone`: optional, at most 30 characters, any Turkish format, it is saved as `+905...`
  - `message`: optional, at most 2000 characters
  - `kvkkConsent`: must be true
  - at least one of `email` or `phone` is required
- **Success:** redirect to `/adoptions/application-received`.
- **Invalid form:** the same page again with the error under each field.
- **Rule broken** (listing not active, or the same contact already has a pending application for this listing): redirect back to the listing with a message.

## Distributed systems and resilience (Module 8)

### Question 11: Resilience patterns

> Where did you apply a retry, timeout, or circuit breaker? What failure was it protecting
> against?
>
> _Recommended length: 100-200 words._

Our only call to an outside system is sending e-mail over SMTP. We protect it in several ways:

| Pattern | Where | Protects against |
|---|---|---|
| **Retry with backoff** | `RetryingNotificationSender`, 3 tries, waits of 1 s and 2 s | a short mail server outage losing a login code or a reminder |
| **Timeout** | `mail.smtp.connectiontimeout`, `timeout`, `writetimeout` = 5000 ms | a mail server that doesn't answer holding a thread for minutes |
| Bulkhead | separate thread pools for e-mail and SMS | a stuck mail server delaying SMS |
| Send after commit | `AsyncNotificationDispatcher` | a failed send changing the page or rolling back data |

The retry logs only the error class and a masked address like `a*********@example.com`. If the thread is interrupted (the app is shutting down), it stops and keeps the interrupt. In the integration tests the retry is set to one try, because no mail server runs there. The retry itself has its own unit tests with a fake sleeper.

We did not add a circuit breaker. There is only one outside system, it is only called from background threads with a limited queue, and it would need a new library.

### Question 12: Consistency trade-offs

> Did any part of your system have to choose between consistency and availability? How did you
> resolve it?
>
> _Recommended length: 0-200 words. Skip if not applicable._

Yes, in adoption approval. The data change itself is **strongly consistent**. It is one transaction, and the listing row is locked first, so two vets approving at the same moment run one after the other. Either everything changes or nothing does.

The e-mails and SMS about the result are sent **after** the commit, in the background. They can arrive a bit later, and in a long mail outage they can be lost. We accepted this trade. Half changed data would be a real problem, but a late e-mail is not. Vaccination reminders work the same way, and if a reminder fails it is released, so the next run tries it again.

## Architecture documentation (Module 9)

### Question 13: Architecture Decision Records

> Include at least one Architecture Decision Record (context, decision, consequences) for a real
> trade-off your group made.

We wrote four ADRs in `docs/adr/`: passwordless login (0001), sessions instead of JWT (0002), one deployable instead of microservices (0003) and the retry decorator (0004). Smaller decisions are in `docs/decisions.md` (19 entries). Here is ADR 0004 in short:

**ADR 0004: Retry decorator for sending e-mail** (Accepted, 2026-12-20)

**Context.** Login codes, reminders and adoption results go out by e-mail. The send already had a 5 second timeout and ran in the background, so pages were never blocked. But every message was tried only once. If the mail server was down for a few seconds, the message was lost. A user waiting for a login code had to wait 60 seconds and ask again, and a reminder was only tried again the next day.

**Decision.** Add `RetryingNotificationSender`, a decorator that wraps another sender and tries a failed send up to 3 times, waiting 1 s and then 2 s. `NotificationSenderConfig` wraps `EmailSender` in it. The values are settings. We wrote the loop ourselves instead of adding Spring Retry or Resilience4j, because the project rules ask us to avoid new dependencies and the logic is about thirty lines.

**Consequences.**
- Good: short outages no longer lose messages, and `EmailSender` did not change.
- Good: the retry is tested on its own and the tests don't really wait.
- Bad: in the worst case one e-mail keeps a thread busy for about 18 seconds (3 × 5 s timeout + 3 s waiting). The e-mail pool has 2 to 4 threads and SMS has its own pool.
- Bad: permanent errors, like a rejected address, are also tried 3 times. A long outage still loses the message.

### Question 14: Architecture diagram

> Include a C4-style (or equivalent) diagram of your overall system architecture and explain the
> steps in it.
>
> _Recommended length: 200-400 words + diagram._

**Level 1, system context:**

![C4 system context diagram](figures/c4-context.png)

Visitors, pet owners and vets use VetClinic in the browser. VetClinic sends e-mails through a mail server (Mailpit in the demo). An SMS gateway is not connected yet. SMS messages are saved in the database and a vet can see them on the SMS outbox page.

**Level 2, containers:**

![C4 container diagram](figures/c4-container.png)

The steps, using a login as the example:

1. **The user opens the site.** The browser talks to the **web application** over HTTP with a session cookie and a CSRF token.
2. **The user enters an e-mail or phone.** The web application normalizes it, makes a 6 digit code, saves only its BCrypt hash in the **database** and commits.
3. **After the commit, the message is queued** on the **notification threads**. The page answers right away and does not wait for the mail server.
4. **The notification threads send the e-mail** to the **mail server**. If it fails, they try again after 1 s and 2 s. An SMS is saved to the `sms_outbox` table instead.
5. **The user types the code.** The web application checks the hash and the limits (5 minutes, 5 wrong tries), renews the session ID and sends a vet to `/vet` and an owner to `/my/pets`.

The **reminder job** runs inside the same application every day at 09:00. It claims doses due in the next 7 days in the database, publishes `VaccineDueEvent`, and the notification threads send the reminders. The web application, the notification threads and the job are one process. Docker Compose runs it next to PostgreSQL and Mailpit.

## Quality evaluation and refactoring (Module 10)

### Question 15: Quality attribute scenario

> State one quality attribute scenario you evaluated your design against (for example: "the
> system should handle a 10x traffic spike without manual intervention"). What did the evaluation
> find?
>
> _Recommended length: 150-300 words._

**Scenario (availability):** "If the mail server is unavailable for a few seconds, a user who asks for a login code should still get it without doing anything, and the page should not get slower."

| Part | Value |
|---|---|
| Source | the mail server |
| Stimulus | it is down for a few seconds, for example while it restarts |
| Artifact | notification module, e-mail channel |
| Environment | normal use, a user just asked for a login code |
| Response | the code still arrives, the page is not slower |
| Measure | delivered when the outage is shorter than about 3 seconds, page time unchanged, no full address in logs |

**What the evaluation found.** We read `AsyncNotificationDispatcher` and `EmailSender` against this scenario. Half of it already passed. The send runs after the commit on its own thread with a 5 second timeout, so the page never waits for the mail server. But each e-mail was tried **only once**. When the send failed, the dispatcher logged a warning and the message was gone. The user had to wait for the 60 second cooldown and press "Send a new code". For reminders the failure released the reminder, but it was only tried again on the next daily run. So the scenario **failed** for the delivery part.

### Question 16: Refactor driven by the evaluation

> Describe a refactor you made as a direct result of that evaluation.
>
> _Recommended length: 100-200 words._

We added **`RetryingNotificationSender`**, a Decorator (task C8, ADR 0004). It implements `NotificationSender`, wraps `EmailSender` and tries a failed send up to 3 times with waits of 1 s and 2 s. `NotificationSenderConfig` builds the wrapped sender, so `NotificationSenderFactory` still has one sender per channel. The code that builds and sends the e-mail did not change, we only removed `@Component` from `EmailSender` (Question 4).

We added 9 tests. They check success on the first try, two failures then success with the right waits, giving up after the last try, one try means no retry, stopping on interrupt, masked logs and invalid settings. The test "two failures then success" is the scenario itself. Now an outage shorter than about 3 seconds no longer loses the message. All 670 tests pass and CI is green. Longer outages can still lose a message. A persistent outbox would be the next step if delivery had to be guaranteed.

## Overall discussion

### Question 17: Struggles

> What were the biggest struggles in the project, and how did you address them?
>
> _Recommended length: 200-400 words._

- **Turkish locale.** Our computers use Turkish, where `"I".toLowerCase()` gives `"ı"`. This broke e-mail normalization and reading enum values, and the bug only showed on our machines. We now always use `Locale.ROOT` and `.mvn/jvm.config` sets an English locale, so builds behave the same everywhere.
- **Database port conflict.** A PostgreSQL installed on Windows used port 5432, so the app connected to the wrong database and Flyway failed with strange errors. We wrote it down as a decision so we don't lose time again.
- **Personal data in logs.** Mail libraries put the full address into their error messages. We log only the error class and use `LogMasker` for addresses and phone numbers. We added tests that check the logs.
- **Two approvals at once.** Two vets could approve the same listing at the same time. We fixed it with one transaction that locks the listing row first.
- **Rate limits in Docker.** Inside Docker every request seemed to come from the same address, so the per address limit locked everybody out. We turned off only that limit in the docker profile. The limits per contact stay on.
- **Working in parallel.** Some of our tasks depended on each other. We wrote the shared method signatures in `CLAUDE.md` first, opened small early PRs (for example the user table before the rest), and added the adoption events early so the reminder work didn't have to wait.
- **Demo data.** Vaccination dates had to stay "due soon" on any day. The seed data uses dates relative to today.

### Question 18: Contributions and AI tool usage

> State each team member's individual contributions. Additionally, state if/how you used
> generative AI tools (ChatGPT, Copilot, etc.) in the project.
>
> _Recommended length: 50-300 words._

We built the project together and reviewed every PR of each other. The tasks were split like this (`docs/TASKS.md`):

**Ceylin Küçük (C tasks):** requirements, use case, sequence and activity diagrams (C1), page layout, security config, shared helpers and CI (C2), notification layer and one-time code login (C3), owner portal and vaccination card (C4), security hardening (C5), vaccination reminders and event listeners (C6), tests, README, demo script and report sections 1–5 (C7), retry decorator, C4 diagrams, ADRs and architecture document (C8).

**Yusuf Bahadır Avcı (Y tasks):** ER, class, state and deployment diagrams (Y1), database schema, entities, seed data, test setup and Dockerfile (Y2), vet panel for owners and pets (Y3), vaccine catalog and vaccination records (Y4), adoption listings with the State pattern, public pages and applications (Y5), approval and ownership transfer (Y6), final Docker setup, UI polish, diagrams and report sections 6–10 (Y7).

**AI tools.** We both used **Claude Code** in IntelliJ. For each task we first asked it for a plan, checked the plan, and only then let it write code. We read the code line by line, ran `./mvnw verify`, and tested the acceptance criteria by hand before opening a PR. Claude also helped us write tests, documents and this report. All decisions and the final review were ours.

### Question 19: Extras

> Did you implement anything not covered by the questions above? What, and why?
>
> _Recommended length: 0-200 words._

- **Passwordless login** with codes that are hashed, expire in 5 minutes and have attempt and rate limits.
- **Mock SMS outbox** page, so phone login works in the demo without paying for SMS.
- **Privacy (KVKK)** consent and a privacy page, because we store personal data.
- **Printable vaccination card** for owners.
- **Reminders sent once per dose**, even if two runs overlap.
- **`/dev/login`**, only in the dev profile, to log in as any demo user while developing.
- **Tests:** 670 tests (unit, MockMvc and Testcontainers), JaCoCo coverage report, CI on every push and PR.
- **Docker healthcheck**, demo script (`docs/demo-script.md`) and README screenshots.
