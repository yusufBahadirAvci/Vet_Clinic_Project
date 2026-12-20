# VetClinic

A website for a veterinary clinic, built for the Software Design course by Ceylin and Yusuf.

- **Visitors** browse adoption listings and apply to adopt a pet.
- **Pet owners** log in with a 6-digit one-time code (OTP) sent to their e-mail or phone, then see their own pets and vaccination cards.
- **Veterinarians** log in the same way and manage owners, pets, vaccinations and adoption listings.

Owners cannot register themselves. A veterinarian creates them, or the system creates them when an adoption is approved.

**Quality attributes that matter most:** security and privacy (owners see only their own records, no personal data
in logs), modifiability (a new notification channel or listing status is one new class), deployability (one command
starts everything) and availability of notifications (a login code still arrives after a short mail server outage).
The design brief, architectural style, bounded contexts and the quality scenario are in `docs/architecture.md`;
architecture decision records are in `docs/adr`.

> Status: all features are done: login, owner portal, vet panel, vaccinations, security hardening, reminders,
> adoption listings, applications, and approval with ownership transfer.

## Screenshots

Taken with the demo data from `db/seed`. All images are in `docs/screenshots`.

| Home page | Log in with a one-time code |
|---|---|
| ![Home page with the hero section, latest listings and how it works](docs/screenshots/home.png) | ![Login page asking for an e-mail address or mobile number](docs/screenshots/login.png) |
| **Adoption listings** | **Adoption listing and application form** |
| ![Adoption listings with filters](docs/screenshots/adoptions.png) | ![One adoption listing with the application form](docs/screenshots/adoption-detail.png) |
| **Owner portal: vaccination card** | **Vet panel: dashboard** |
| ![Vaccination card of a pet with due and overdue doses](docs/screenshots/vaccination-card.png) | ![Vet dashboard with owner, pet, due vaccination and pending application counts](docs/screenshots/vet-dashboard.png) |

## Tech stack

Java 21, Spring Boot 4.1 (Maven), Thymeleaf + Bootstrap 5, Spring Security (session based, no JWT), Spring Data JPA,
Bean Validation, PostgreSQL 16, Flyway, Spring Mail + Mailpit, Lombok, JUnit 5 + Mockito + Testcontainers, Docker Compose.
`docs/decisions.md` records why each choice was made.

## Quick start

Docker must be running.

```bash
docker compose up --build
```

| What | Address |
|---|---|
| Application | http://localhost:8080 |
| Mailpit (inbox for all e-mails) | http://localhost:8025 |

The `docker` profile loads the demo data from `db/seed`. `/dev/login` exists only in the `dev` profile, so in Docker you log in with a code.

### Run for development

```bash
docker compose up -d db mailpit
./mvnw spring-boot:run
```

The `dev` profile is the default. It loads the demo data and enables `/dev/login`, a page that logs you in as any seeded user without a code.

## Demo accounts

All accounts come from the seed data. Enter the e-mail address or the phone number on `/login`.

| Role | Name | Log in with | Where to read the code |
|---|---|---|---|
| Veterinarian | Dr. Elif Yılmaz | `elif.yilmaz@example.com` | Mailpit |
| Veterinarian | Dr. Murat Kaya | `murat.kaya@example.com` or `+905321112233` | Mailpit (e-mail) or SMS outbox (phone) |
| Owner | Ayşe Demir | `ayse.demir@example.com` | Mailpit |
| Owner | Mehmet Çelik | `mehmet.celik@example.com` | Mailpit |
| Owner | Zeynep Arslan | `+905334445566` | SMS outbox |
| Owner | Emre Şahin | `+905427778899` | SMS outbox |
| Owner | Fatma Öztürk | `fatma.ozturk@example.com` or `+905051234567` | Mailpit or SMS outbox |
| Owner | Burak Aydın | `burak.aydin@example.com` or `+905469876543` | Mailpit or SMS outbox |

**Where do I see the code?**
- E-mail login: open Mailpit (http://localhost:8025).
- Phone login: SMS is simulated. The message is stored in the database and shown on `/vet/sms-outbox`, which only a veterinarian can open. Log in as a veterinarian first (in another browser or a private window).
- A code is valid for 5 minutes. After 5 wrong attempts it is cancelled. A new code can be requested after 60 seconds, at most 5 per hour.

**Vaccination reminders:** a veterinarian can press the reminder button (`POST /vet/reminders/run`) to send reminders for doses due within 7 days. The daily 09:00 job is switched off in the dev and docker profiles so it does not use up the demo data; set `REMINDERS_ENABLED=true` to turn it on.

## Architecture

Layers: Controller → Service → Repository. Controllers contain no business logic and entities never reach the views (forms and DTOs are used).

```
com.vetclinic
├── auth          OTP, login/logout, SecurityConfig, CurrentUserService, SessionLoginService
├── notification  NotificationSender (Strategy), EmailSender, MockSmsSender, Factory, NotificationService, event listeners
├── user          User entity, owner management in the vet panel
├── pet           Pet entity, pet management, owner portal, PetProfileFacade
├── vaccination   Vaccine, Vaccination, vaccination management, reminder job
├── adoption      Listings (State pattern), public pages, applications, adoption events
└── common        ContactNormalizer, AgeFormatter, LogMasker, error handling, Clock, home page
```

Diagrams are in `docs/uml` (PlantUML sources and PNG exports, see `docs/uml/README.md`), including C4 context and container
diagrams (`c4-context.puml`, `c4-container.puml`). Requirements are in `docs/requirements.md`.

### Design patterns

| Pattern | Class | File | Why |
|---|---|---|---|
| Strategy | `NotificationSender`, `EmailSender`, `MockSmsSender` | `notification/` | E-mail and SMS are interchangeable ways to deliver a message. A real SMS provider is one more class, nothing else changes. |
| Factory | `NotificationSenderFactory` | `notification/NotificationSenderFactory.java` | Picks the sender for a channel from the senders Spring injects. |
| Decorator | `RetryingNotificationSender` | `notification/RetryingNotificationSender.java` | Adds retries with backoff to any sender. `EmailSender` is wrapped in it, so a short mail server outage does not lose a login code (ADR 0004). |
| Facade | `PetProfileFacade` | `pet/service/PetProfileFacade.java` | One call builds the pet page (pet, vaccinations, status, age) so the controller stays thin. |
| Observer | `VaccineReminderJob`, `VaccineDueEvent`, `VaccineReminderListener` | `vaccination/`, `notification/listener/` | The job only announces that a dose is due; a listener decides how to notify. |
| Observer | `PetAdoptedEvent`, `ApplicationRejectedEvent`, `AdoptionNotificationListener` | `adoption/event/`, `notification/listener/` | Adoption results are sent after the transaction commits. |
| State | `ListingState`, `DraftState`, `ActiveState`, `ReservedState`, `AdoptedState`, `ClosedState` | `adoption/domain/state/` | Each listing status allows only its own transitions; an invalid one throws `IllegalStateTransitionException`, without `if/else` chains on the status. |

## Security

- One-time codes are hashed with BCrypt; the plain code is never stored or logged.
- Code limits: 5 wrong attempts, 60 seconds between codes, 5 codes per hour (per contact), plus per-address limits outside Docker.
- Sessions: new session ID after login (session fixation), `HttpOnly` and `SameSite=Lax` cookie, 30 minute timeout.
- CSRF protection is enabled everywhere.
- Owners only reach their own records. Another owner's pet returns 404, not 403 (`findByIdAndOwnerId`).
- A deactivated user is logged out on the next request.
- Logs never contain codes, full phone numbers or full e-mail addresses (`LogMasker`).
- E-mails are sent in the background after the transaction commits, with a 5 second SMTP timeout and up to 3 tries
  (waits of 1 s and 2 s), so a slow or briefly unavailable mail server neither blocks a page nor loses the message.

## Tests

```bash
./mvnw verify
```

Docker must be running because the database tests use Testcontainers. Unit tests cover the services, MockMvc tests cover the controllers, and the integration tests extend `AbstractIntegrationTest`.

The coverage report (JaCoCo, unit and integration tests together) is written to `target/site/jacoco/index.html`.

## Team workflow

`main` is protected. Work happens on `feature/<task-code>-<short-name>` branches, every change goes through a pull request that the other team member reviews, and CI must be green. Project rules are in `CLAUDE.md`.
