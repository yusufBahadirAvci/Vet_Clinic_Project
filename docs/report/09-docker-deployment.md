# 9. Docker and deployment

> Author: Yusuf (Y7) · Related: `docs/requirements.md` (NFR-09), `docs/uml/deployment.puml`, `docker-compose.yml`, `Dockerfile`, `docs/decisions.md` (decisions 6, 15)

![Deployment diagram](../uml/png/deployment.png)

## 9.1 Problem

A reviewer should be able to start the whole system, with demo data, by running one command on a machine that has
only Docker (NFR-09). The two developers also need the same database and mail server locally, without installing
PostgreSQL or an SMTP server.

## 9.2 Compose services

`docker compose up --build` starts three containers on one compose network:

| Service | Image | Ports (host:container) | Role |
|---|---|---|---|
| `app` | built from `Dockerfile` | `8080:8080` | The Spring Boot application, `SPRING_PROFILES_ACTIVE=docker` |
| `db` | `postgres:16` | `5432:5432` | Database `vetclinic` (user and password `vetclinic`), data in the named volume `pgdata` |
| `mailpit` | `axllent/mailpit` | `1025:1025` (SMTP), `8025:8025` (web UI) | Catches every e-mail; the login codes are read at http://localhost:8025 |

Inside the network the app reaches the other containers by service name (`db:5432`, `mailpit:1025`). The published
ports serve the browser and local development. A developer runs `docker compose up -d db mailpit` and starts the
app from the IDE or with `./mvnw spring-boot:run`, which then uses `localhost:5432` and `localhost:1025`.

**`Dockerfile`** – two stages:

1. **Build** (`eclipse-temurin:21-jdk`): copies `mvnw`, `pom.xml` and `.mvn` first and downloads dependencies, so
   this layer is cached until `pom.xml` changes. Then it copies `src` and runs `./mvnw package -DskipTests`.
   Tests are skipped here because Testcontainers needs Docker inside the build; they run in CI and with `./mvnw verify`.
2. **Runtime** (`eclipse-temurin:21-jre`): only the JAR, run as a non-root system user `app`. The entry point passes
   `-Duser.language=en -Duser.country=US`, the same locale as `.mvn/jvm.config` (CLAUDE.md rule 15).

## 9.3 Profiles

| Profile | Used by | Database | Flyway locations | Special settings |
|---|---|---|---|---|
| `dev` (default) | `./mvnw spring-boot:run`, IDE | `localhost:5432` | `db/migration` + `db/seed` | `/dev/login` (one-click login, `@Profile("dev")`); reminder schedule off |
| `docker` | the `app` container | `db:5432`, mail `mailpit:1025` | `db/migration` + `db/seed` | per-IP OTP limits off; reminder schedule off; **no** `/dev/login` |
| `test` | `./mvnw verify`, CI | Testcontainers `postgres:16` | `db/migration` only | no seed; reminder schedule off; notifications sent before the request returns |

The base `application.yaml` holds what all profiles share: `ddl-auto=validate`, `open-in-view=false`, a 30-minute
session with an `HttpOnly`, `SameSite=Lax` cookie, 5-second SMTP timeouts, and the public base URL for e-mail links
(`APP_BASE_URL`).

## 9.4 Seed loading

The `docker` profile adds `classpath:db/seed`, so Flyway runs `V1__init` and then `V1000__demo_data` and
`V1001__demo_pets_vaccines_adoptions` on an empty volume. The result is 8 users (2 vets, 6 owners), 15 pets (10 owned,
5 for adoption), 7 vaccines, 25 vaccination records, 5 listings (3 `ACTIVE`, 1 `RESERVED`, 1 `DRAFT`) and 4
applications. Without `db/seed` the app in Docker would start empty and the demo would not work. The seed dates are
relative to `CURRENT_DATE`, so the overdue and due-soon examples are right on the day the volume is created.
Flyway runs only the migrations that are new, so data survives `docker compose down` and `up`. To get a fresh
demo database, run `docker compose down -v` to delete the `pgdata` volume.

The daily reminder schedule (09:00) is off in `dev` and `docker` (`REMINDERS_ENABLED=false`). Otherwise it could
mark the demo vaccinations as reminded before the "Send vaccination reminders now" button is shown.

## 9.5 Healthcheck and start order

```yaml
db:
  healthcheck:
    test: ["CMD-SHELL", "pg_isready -U vetclinic -d vetclinic"]
    interval: 5s
    timeout: 5s
    retries: 10
app:
  healthcheck:
    test: ["CMD-SHELL", "curl -fsS -o /dev/null http://localhost:8080/ || exit 1"]
    interval: 10s
    timeout: 5s
    retries: 5
    start_period: 40s
  depends_on:
    db:      { condition: service_healthy }
    mailpit: { condition: service_started }
```

`depends_on` alone only waits until the database **container** has started, while PostgreSQL may still be initializing.
Flyway would then fail and the app would exit. With `service_healthy` Compose starts the app only after
`pg_isready` succeeds. Mailpit starts within a moment, and a failed e-mail would only be logged, so
`service_started` is enough there.

The **app** has its own healthcheck, so `docker compose ps` shows it as `healthy` only when it really answers:

- It requests the public home page. That page also loads the latest listings, so a healthy app has finished its
  Flyway migrations and can reach the database. `-f` makes curl fail on an HTTP error status (4xx/5xx).
- No new dependency: there is no Spring Boot Actuator. `curl` is already part of the `eclipse-temurin:21-jre` runtime
  image (Ubuntu based; `wget` and `bash` are there too, `nc` is not). If a later base image dropped curl, a bash
  `/dev/tcp/localhost/8080` check would be the fallback, but it only proves that the port is open.
- `start_period: 40s` gives the JVM, Flyway and the seed time to start. Failed checks in that period do not count.
  After it, five failed checks in a row (about 50 s) mark the container `unhealthy`.
- Compose only reports the status; nothing waits for it or restarts the container. If another service were added later,
  it could use `condition: service_healthy` on `app`.

## 9.6 Per-IP limits off in Docker

The OTP limits (decision 15) work per contact (60 s between codes, 5 per hour, lockout after 5 wrong codes) and per
IP address. Behind Docker's port forwarding, requests from the host can all arrive from the same gateway address.
With a per-IP limit, a few login attempts during the demo would lock **everyone** out. So
`vetclinic.rate-limit.per-ip.enabled=false` in `application-docker.yaml`. The per-contact limits stay on, and they
are what NFR-03 requires. In a real deployment behind a reverse proxy, the real client address would come from the
proxy header and the per-IP limit would be switched on again.

## 9.7 Checked from a clean clone

For task Y7 the repository was cloned into an empty folder and started with `docker compose down -v` followed by
`docker compose up --build`. Flyway applied 3 migrations (`1`, `1000`, `1001`). The app started in about 5 seconds
after the database was healthy, and `psql` showed the counts in 9.4. `/`, `/adoptions` and `/login` answered 200,
`/dev/login` redirected to the login page, and a login code reached Mailpit.

## 9.8 Tests

`DevLoginDisabledInDockerProfileTest` (the `/dev/login` beans do not exist in the `docker` profile and the URLs redirect
anonymous visitors to the login page), `DevLoginDisabledTest`, `FlywayMigrationTest` (the `test` profile loads no
seed), `OtpRateLimiterTest` (per-IP limits can be switched off while per-contact limits still apply). CI
(`.github/workflows/ci.yml`) runs `./mvnw -B verify` on Ubuntu with Docker available for Testcontainers (chapter 10).
