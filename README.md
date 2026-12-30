# Zenmo

Multi-user spending, credit card and loan tracker backend. REST API for accounts, credit card statements, loans and
their payments, recurring bills, categories, transactions and transfers, with JWT authentication.

## Tech stack

- **Java 25** · **Spring Boot 4** (Web MVC on Jetty, Security, JDBC, Validation, Actuator)
- **PostgreSQL** with plain `JdbcTemplate` repositories (no JPA/ORM — every query is hand-written SQL)
- **Flyway** migrations via the standalone `zenmo-migrate` module
- **JWT** (access + refresh tokens, JJWT)
- **Testcontainers** (integration tests on PostgreSQL 19 in Docker)

## Requirements

- JDK 25+
- Maven 3.9+
- PostgreSQL 14+ (for local run)
- Docker (for the integration tests in `mvn verify`)

## Quick start

### 1. Database

Create database and user (these match the `dev` profile defaults):

```sql
CREATE USER zenmo WITH PASSWORD 'zenmo-pass';
CREATE DATABASE zenmodb OWNER zenmo;
```

Connect to `zenmodb` and enable the `pgcrypto` extension (used for `gen_random_uuid()`):

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
```

### 2. Database migrations

SQL migrations live in `zenmo-migrate/src/main/resources/db/migration/`. Apply them **before** starting the API (same
database the app uses):

```bash
mvn -pl zenmo-migrate -am package -DskipTests
java -jar zenmo-migrate/target/zenmo-migrate.jar
```

Connection defaults: `jdbc:postgresql://localhost:5432/zenmodb`, user `zenmo`, password `zenmo-pass`. Override with
environment variables:

| Variable                    | Description |
|-----------------------------|-------------|
| `ZENMO_DATASOURCE_URL`      | JDBC URL    |
| `ZENMO_DATASOURCE_USERNAME` | DB user     |
| `ZENMO_DATASOURCE_PASSWORD` | DB password |

Or JVM system properties: `zenmo.datasource.url`, `zenmo.datasource.username`, `zenmo.datasource.password`.

Migrations:

| Version | Description                                   |
|---------|-----------------------------------------------|
| V1      | `app_user`                                    |
| V2      | `refresh_token`                               |
| V3      | `account`                                     |
| V4      | `category`                                    |
| V5      | `transactions`                                |
| V6      | `statement` (drops `account.statement_balance`) |
| V7      | `loan_payments`, `transactions.loan_payment_id` (loans) |
| V8      | `bills` (recurring monthly bills), `transactions.bill_id` (bill payments) |
| V9      | `email_outbox`, `email_token`, `app_user.email_verified_at` and `time_zone` (email) |

Never edit a migration that has been released: production has already applied it, so Flyway's checksum check would fail
and the API wouldn't start. Add a new version instead.

The migrations create no users. For a local test user (`test@email.com`), run `dev/test-user.sql` from the parent
`zenmo` repository after migrating (see the comment at its top).

### 3. Configuration

Config lives in `zenmo-app/src/main/resources/`. The active profile is set by `SPRING_PROFILES_ACTIVE` and defaults
to `dev`.

| File                          | Purpose                                                                    |
|-------------------------------|----------------------------------------------------------------------------|
| `application.properties`      | Shared settings (port, Jetty, JWT TTLs, Actuator)                          |
| `application-dev.properties`  | Local PostgreSQL (`zenmodb` / `zenmo` / `zenmo-pass`), dev JWT secret      |
| `application-prod.properties` | Health-only Actuator, no lazy init, CORS only for the site, logs to `/app/logs`; secrets come from env variables |

Key properties:

| Property                        | Default                         | Description                         |
|---------------------------------|---------------------------------|-------------------------------------|
| `server.port`                   | `8080`                          | HTTP port                           |
| `spring.datasource.url`         | `${SPRING_DATASOURCE_URL}`      | DB URL (dev: `localhost:5432/zenmodb`) |
| `spring.datasource.username`    | `${SPRING_DATASOURCE_USERNAME}` | DB user (dev: `zenmo`)              |
| `spring.datasource.password`    | `${SPRING_DATASOURCE_PASSWORD}` | DB password (dev: `zenmo-pass`)     |
| `zenmo.jwt.secret`              | `${ZENMO_JWT_SECRET}`           | HS256 secret (**set in production**) |
| `zenmo.jwt.issuer`              | `zenmo`                         | JWT issuer                          |
| `zenmo.jwt.access-ttl-seconds`  | `900` (15 min; dev: 1 h)        | Access token TTL                    |
| `zenmo.jwt.refresh-ttl-seconds` | `604800` (7 days; dev: 8 h)     | Refresh token TTL                   |
| `zenmo.refresh-cookie.secure`   | `true` (dev: `false`)           | `Secure` flag on the refresh cookie; env `ZENMO_REFRESHCOOKIE_SECURE` |
| `zenmo.refresh-cookie.name`     | `zenmo_refresh`                 | Refresh cookie name                 |
| `zenmo.refresh-cookie.path`     | `/api/auth`                     | Refresh cookie path                 |
| `zenmo.registration-enabled`    | `${ZENMO_REGISTRATION_ENABLED:true}` | `false` turns sign-up off (403). Register your own account first |
| `zenmo.auth-limits.logins-per-ip` / `…-window` | `10` / `1m`      | Login attempts per client IP        |
| `zenmo.auth-limits.failed-logins-per-email` / `…-window` | `5` / `15m` | Wrong passwords per email, from any IP |
| `zenmo.auth-limits.registrations-per-ip` / `…-window` | `5` / `1h` | Registration attempts per client IP |
| `zenmo.auth-limits.email-verifications-per-ip` / `…-window` | `10` / `1m` | Confirmation links opened per client IP |
| `zenmo.auth-limits.verification-emails-per-user` / `…-window` | `3` / `1h` | Confirmation links requested per user |
| `zenmo.auth-limits.verification-emails-per-user-per-day` | `5` | Confirmation links requested per user in 24 h |
| `zenmo.auth-limits.verification-emails-per-ip-per-day` | `10` | Confirmation links requested per client IP in 24 h |
| `zenmo.auth-limits.verification-emails-per-day` | `50` | All confirmation emails in 24 h, registrations included; counted in the DB. Beyond it, users are registered without the email |
| `zenmo.auth-limits.password-reset.per-ip` / `…-window` | `10` / `1m` | Password resets per client IP |
| `zenmo.auth-limits.password-reset.emails-per-address` / `…-window` | `3` / `1h` | Reset links requested per email address, registered or not |
| `zenmo.auth-limits.password-reset.emails-per-address-per-day` | `5` | The same in 24 h |
| `zenmo.auth-limits.password-reset.emails-per-ip-per-day` | `10` | Reset links requested per client IP in 24 h |
| `zenmo.auth-limits.password-reset.emails-per-day` | `40` | All password reset emails in 24 h; counted in the DB. Beyond it, a request gets a 429 |
| `zenmo.cors.allowed-origins`    | localhost and 127.0.0.1, ports 5173 and 3000 (prod: `https://zenmo.fyi`) | Origins that may call the API from a browser, comma-separated; env `ZENMO_CORS_ALLOWED_ORIGINS` |
| `zenmo.default-time-zone`       | `${ZENMO_DEFAULT_TIME_ZONE:}`   | Zone for "today" when a request has no `X-Time-Zone` header (empty = the server's zone, UTC in Docker) |
| `zenmo.mail.enabled`            | `${ZENMO_MAIL_ENABLED:false}` (dev: `true`) | `false` = emails are neither queued nor sent |
| `zenmo.mail.from`               | `${ZENMO_MAIL_FROM:Zenmo <no-reply@zenmo.fyi>}` | Sender; its domain must be verified in Resend |
| `spring.mail.host` / `.port`    | `${ZENMO_MAIL_HOST:smtp.resend.com}` / `${ZENMO_MAIL_PORT:587}` (dev: `localhost:1025`) | SMTP server; STARTTLS is required outside dev |
| `spring.mail.password`          | `${ZENMO_MAIL_PASSWORD:}`       | Resend API key; required when email is enabled (not in dev) |
| `zenmo.web-url`                 | `${ZENMO_WEB_URL:https://zenmo.fyi}` (dev: `http://localhost:5173`) | Address of the web UI, for the links in emails |

In `prod` all beans are created at startup (`spring.main.lazy-initialization=false`), so a broken config stops the app
instead of failing the first request; other profiles start lazily.

### 4. Run

From `zenmo-back/`:

```bash
mvn -pl zenmo-app spring-boot:run
```

Or build and run the API JAR:

```bash
mvn clean package -DskipTests
java -jar zenmo-app/target/zenmo.jar
```

#### Email in development

The dev profile sends all email to [Mailpit](https://mailpit.axllent.org/), which shows it on <http://localhost:8025>
and delivers nothing. Without it the API works too; emails stay queued and are retried.

```bash
docker run -d --name zenmo-mailpit -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 axllent/mailpit:v1.35.1
```

Emails are queued in `email_outbox` and sent by a background worker within about 10 s. To check delivery (also in
production, with your own address), queue a test email for a registered user:

```sql
INSERT INTO email_outbox (user_id, type) SELECT id, 'TEST' FROM app_user WHERE email = 'test@email.com';
SELECT status, attempts, next_attempt_at, last_error FROM email_outbox ORDER BY created_at DESC LIMIT 5;
```

A failed email is retried 7 times over about 33 hours, then marked `FAILED`. So is an email still unsent 2 days after it
was queued, e.g. because email was turned off in between. `SKIPPED` = not needed any more when its turn came (the address
was already confirmed).

### 5. Tests and quality checks

Unit tests need no database. Integration tests run on PostgreSQL 19 in a Docker container (Testcontainers), with
the schema built by the `zenmo-migrate` migrations, so Docker must be running for `mvn verify`:

```bash
mvn clean test                                               # unit tests (*Test)
mvn verify                                                   # + integration tests (*IT, Docker), JaCoCo ≥ 80%, PIT
mvn verify -DskipITs                                         # without integration tests (no Docker)
mvn verify -DskipPitest                                      # without PIT mutation tests
mvn -pl zenmo-app -Dtest=AccountServiceTest test             # single test class
mvn checkstyle:check                                         # Google Java Style

# PIT mutation tests only (≥ 80% test strength)
mvn -pl zenmo-app test-compile org.pitest:pitest-maven:mutationCoverage
```

### 6. Releases (Docker images)

CI (`.github/workflows/maven.yml`) builds and tests every pull request and every push to `main`, but publishes the
`zenmo-back` and `zenmo-migrate` images to GHCR only for a version tag `vX.Y.Z` on a commit on `main` (pushed by hand,
or created with a GitHub Release, whose target must be `main`: otherwise the Release is left without images). The tag
must equal `<revision>` in `pom.xml`. The images get the tags `X.Y.Z` and `latest` (`latest` only for the highest tag,
so rebuilding an older release doesn't move it back), and the workflow creates the GitHub Release with generated notes
if it doesn't exist yet. Two parallel jobs check the code: `build` (everything except PIT) and `mutation-tests` (PIT);
images are published only when both pass. To release, after the version bump is merged:

```bash
git checkout main && git pull
tag="v$(sed -nE 's|.*<revision>(.+)</revision>.*|\1|p' pom.xml)" && git tag "$tag" && git push origin "$tag"
```

`docker-compose.yml` runs `latest` unless `ZENMO_BACK_VERSION` (API + migrate) or `ZENMO_UI_VERSION` pins a version.

### 7. Upgrading PostgreSQL to a new major version

A new major version (e.g. `postgres:18` → `postgres:19`) doesn't start on the old version's data: dump it, start the
new version on an empty volume and restore. Make a [manual backup](#manual-backup) first. For the Compose stack, with the **old** `docker-compose.yml` still in place:

```bash
docker compose stop ui api
docker compose exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -Fc "$POSTGRES_DB"' > zenmodb.dump
docker compose down
# Keep a copy of the old data for a rollback, then free the volume
docker volume create zenmo_postgres_data_old
docker run --rm -v zenmo_postgres_data:/from:ro -v zenmo_postgres_data_old:/to postgres:18 cp -a /from/. /to
docker volume rm zenmo_postgres_data
```

Check that each command succeeded before removing the volume. Then switch to the new `docker-compose.yml` and restore
before anything else starts (the migrations must not run on the empty database first):

```bash
docker compose up -d --wait postgres
docker compose exec -T postgres sh -c 'pg_restore -U "$POSTGRES_USER" --exit-on-error -d "$POSTGRES_DB"' < zenmodb.dump
docker compose up -d
```

### 8. Deploy with Docker Compose

`docker-compose.yml` runs PostgreSQL, the migrations, the API (`prod` profile) and the web UI (Caddy, HTTPS for
`zenmo.fyi`). The server needs Docker, this file, `postgres-conf/`, DNS for `zenmo.fyi` pointing to it, and open ports
80 and 443. Put the settings in a `.env` file next to `docker-compose.yml` (git-ignored; never commit it):

```bash
# Required
POSTGRES_USER=zenmo
POSTGRES_PASSWORD=change-me
POSTGRES_DB=zenmodb
POSTGRES_PORT=5432
ZENMO_JWT_SECRET=change-me
CADDY_ACME_EMAIL=you@domain.tld
```

- `POSTGRES_PASSWORD`: choose it before the first start; PostgreSQL reads it only when it creates its data volume.
- `POSTGRES_PORT`: the port inside the Compose network, so keep `5432`.
- `ZENMO_JWT_SECRET`: at least 32 bytes, or the API doesn't start; generate it with `openssl rand -base64 48`.
- `CADDY_ACME_EMAIL`: Let's Encrypt contact. Any address will do for local plain HTTP.

Keep `.env` on the server: every `docker compose` command reads it. It holds secrets in plain text, so make it readable
only by its owner (`chmod 600 .env`) and keep a copy in a password manager.

Optional:

| Variable                                 | Default             | Description                                             |
|------------------------------------------|---------------------|---------------------------------------------------------|
| `ZENMO_BACK_VERSION`, `ZENMO_UI_VERSION` | `latest`            | Image versions (API + migrate, web UI), e.g. `0.0.31`   |
| `ZENMO_REGISTRATION_ENABLED`             | `true`              | `false` turns sign-up off; register your account first  |
| `ZENMO_CORS_ALLOWED_ORIGINS`             | `https://zenmo.fyi` | Origins that may call the API from a browser            |
| `ZENMO_DEFAULT_TIME_ZONE`                | empty (UTC)         | Zone for "today" when a client sends none               |
| `ZENMO_REFRESHCOOKIE_SECURE`             | `true`              | `false` only for plain HTTP on a host other than localhost |
| `ZENMO_MAIL_ENABLED`                     | `false`             | `true` sends email through Resend                       |
| `ZENMO_MAIL_PASSWORD`                    | empty               | Resend API key; required when email is enabled          |
| `ZENMO_MAIL_FROM`                        | `Zenmo <no-reply@zenmo.fyi>` | Sender; verify its domain in Resend first      |
| `ZENMO_MAIL_HOST`, `ZENMO_MAIL_PORT`     | `smtp.resend.com`, `587` | SMTP server; if the host blocks 587, use `2587`    |
| `ZENMO_WEB_URL`                          | `https://zenmo.fyi` | Address of the web UI, for the links in emails          |
| `HTTP_PORT`, `HTTPS_PORT`                | `80`, `443`         | Published ports                                         |
| `API_LOGS_PATH`                          | `./logs/api`        | Host directory for the API's log files                  |

The API runs as user id 10001, so on Linux create its log directory once and give it to that user:

```bash
mkdir -p logs/api && sudo chown 10001:10001 logs/api
```

Start or upgrade, then check it. Before an upgrade, make a [manual backup](#manual-backup). If `.env` pins `ZENMO_BACK_VERSION` / `ZENMO_UI_VERSION`, set the new versions there
first; `docker compose up -d` also applies any other change in `.env`:

```bash
docker compose pull
docker compose up -d
curl https://zenmo.fyi/health   # {"status":"UP"}; 503 = database down, 502 = API down
```

`Started` in the output of Docker Compose only means that the container runs, so always check `/health`. The containers
keep the full paths of the files they mount: after moving the folder of `docker-compose.yml`, run `docker compose up -d`
there to recreate them (`start` and `restart` keep the old paths).

For local plain HTTP, mount `Caddyfile.dev` as described in the `zenmo-ui` README.

## API overview

Base URL: `http://localhost:8080` (or your `server.port`).

`/api/auth/**` and `/actuator/health`, `/actuator/info` are public; every other endpoint requires the header
`Authorization: Bearer <accessToken>` (`/api/auth/me` also needs the token to identify the user). Every resource is scoped to the current user.

A missing, invalid or expired access token returns **401** with a JSON error body (clients should refresh and retry);
403 means authenticated but not allowed. A duplicate (email, account name + type, category name) returns **409** with
a `message` saying which. Errors are JSON (`status`, `error`, `message`, `path`, plus `fieldErrors` for invalid
fields) with a readable `message`. "Today" (statement status, closing dates) is the caller's date: send the IANA zone
in an `X-Time-Zone` header (the web UI does), else `zenmo.default-time-zone` (`ZENMO_DEFAULT_TIME_ZONE`; empty = the
server's zone) is used. `DELETE` is idempotent: always **204**, also when the row is already gone or belongs to
another user (it is then left untouched).

Register, login and refresh return both tokens in the JSON body (native clients) **and** set the refresh token as a
cookie: `zenmo_refresh; HttpOnly; SameSite=Strict; Path=/api/auth` (+ `Secure` outside dev), used by the web UI.
The refresh token rotates on every refresh; the previous one stops working.

### Auth

| Method | Path                 | Auth | Description                                                                                    |
|--------|----------------------|------|------------------------------------------------------------------------------------------------|
| `GET`  | `/api/auth/config`   | No   | `{ "registrationEnabled", "passwordResetEnabled" }`: whether sign-up is open, and whether a forgotten password can be reset (email is on) |
| `POST` | `/api/auth/register` | No   | Body: `{ "email", "password" }` (password: at least 8 characters, at most 72 bytes in UTF-8); returns `{ "accessToken", "refreshToken" }`. 409 if the email is taken, 403 if registration is closed, 429 over the limit |
| `POST` | `/api/auth/verify-email` | No | Body: `{ "token" }` from the confirmation link; 204. 400 if it is invalid, expired (24 h) or used, 429 over the limit |
| `POST` | `/api/auth/forgot-password` | No | Body: `{ "email" }`; emails a reset link if the address is registered. Always 204, so it doesn't tell whether it is. 409 if email is turned off, 429 over a limit |
| `POST` | `/api/auth/reset-password` | No | Body: `{ "token", "newPassword" }` (password: at least 8 characters, at most 72 bytes in UTF-8); 204. 400 if the token is invalid, expired (30 min) or used, 429 over the limit |
| `POST` | `/api/auth/login`    | No   | Same body/response. 401 for wrong credentials, 429 over the limit                              |
| `POST` | `/api/auth/refresh`  | No   | Body `{ "refreshToken" }` or the `zenmo_refresh` cookie (body wins); returns new tokens + cookie. 401 if missing/invalid/expired/revoked, or already used, also by a parallel request |
| `POST` | `/api/auth/logout`   | No   | Body `{ "refreshToken" }` or the cookie; revokes the token, clears the cookie; always 204        |
| `GET`  | `/api/auth/me`       | Yes  | Current user                                                                                   |

Login and registration are rate limited (`zenmo.auth-limits.*`). Over a limit they return **429** with `Retry-After`
(seconds) and the same message whether or not the email is registered. A successful login clears the email's failed
attempts. While an email is over its limit, the right password gets a 429 too; existing sessions keep working, since
refresh and logout are not limited. The counters are in memory: per API instance, and a restart resets them.

The client IP (IPv6: its /64 network) comes from `X-Real-IP`, which is trusted only from a private or loopback peer. The
reverse proxy must overwrite that header, as `zenmo-ui/caddy/zenmo-app.caddy` does. Rejected attempts are logged as WARN
with the IP; after deploying, check there that real client IPs appear and not the Docker gateway's.

Registering also queues an email with a confirmation link, `<zenmo.web-url>/confirm-email#token=…` (only while email is
enabled). Users can log in without confirming. Every email has its own link; using one invalidates the user's others.
The time zone from `X-Time-Zone` is saved with the new user.

A password reset link is `<zenmo.web-url>/reset-password#token=…`. Using it also confirms the address, invalidates the
user's other links (also those still queued), unblocks the login after too many wrong passwords and ends all sessions: refresh tokens stop working
at once, access tokens when they expire (15 min). A request that couldn't be sent within an hour is dropped.

### Email settings

| Method | Path                               | Description                                                         |
|--------|------------------------------------|---------------------------------------------------------------------|
| `GET`  | `/api/email-settings`              | `{ "email", "emailVerified", "emailEnabled" }`; `emailEnabled` = the API sends email |
| `POST` | `/api/email-settings/verification` | Sends another confirmation link; 204, also without an email when already confirmed. 409 if email is turned off, 429 over a limit (per user, per IP or all confirmation emails) |

### Accounts

| Method   | Path                 | Description                     |
|----------|----------------------|---------------------------------|
| `GET`    | `/api/accounts`      | List current user's accounts    |
| `GET`    | `/api/accounts/{id}` | Get one account                 |
| `POST`   | `/api/accounts`      | Create account                  |
| `PATCH`  | `/api/accounts/{id}` | Update account (partial)        |
| `DELETE` | `/api/accounts/{id}` | Delete account                  |

Request body (`POST`; for `PATCH` see below):

| Field              | Type    | Required | Notes                                          |
|--------------------|---------|----------|------------------------------------------------|
| `name`             | string  | Yes      | Max 200 chars; trimmed, must not be empty after trimming; unique per user + type, ignoring case (else `409`) |
| `type`             | enum    | Yes      | `CHECKING`, `CASH`, `SAVINGS`, `CREDIT`, `LOAN` |
| `currency`         | string  | Yes      | 3 letters `A`–`Z` (e.g. `USD`), else `400`; trimmed and stored upper-case |
| `creditLimit`      | decimal | No       | `CREDIT` only                                  |
| `currentBalance`   | decimal | No       | Defaults to `0`. For `CREDIT` and `LOAN`, negative = owed. Ignored for `LOAN` on create (it starts at −`loanAmount`) |
| `paymentDueDay`    | integer | `CREDIT` | 1–31; required for `CREDIT`, optional for `LOAN`, must be empty otherwise |
| `closingDay`       | integer | `CREDIT` | 1–31; required for `CREDIT`, must be empty otherwise |
| `loanAmount`       | decimal | `LOAN`   | > 0, at most 2 decimals; required for `LOAN` (the amount borrowed) |
| `loanStartDate`    | date    | `LOAN`   | `YYYY-MM-DD`; required for `LOAN`; payments can't be dated before it |
| `monthlyPayment`   | decimal | No       | `LOAN` only; > 0, at most 2 decimals (clients prefill payments with it) |

`PATCH /api/accounts/{id}` takes the same fields, all optional: send only what changes. A missing or `null` field
keeps the stored value, so a balance changed by a transaction meanwhile is never overwritten by an edit that didn't
touch it. Present fields are validated as above (e.g. a `name` that is empty after trimming → `400`). The merged account must be valid: switching
to `CREDIT` needs both days (sent now or already stored); switching away from `CREDIT` clears the days and, unless a new
one is sent, the credit limit. A `LOAN` stays a `LOAN` and no other type becomes one (`400`); a new `loanAmount`
moves the balance by the difference (unless `currentBalance` is sent too) and can't be less than the principal already
paid, and `loanStartDate` can't move past the first payment (`400`). A `PATCH` of a loan's `currentBalance` is the only
manual correction of its balance. Only columns whose value really changes are written (amounts compare by value, so
`100` equals `100.00`); a PATCH that changes nothing writes nothing. `PUT` is not supported (`405`).

Response: the fields above (without the ones that don't apply to the type, which are `null`) plus `id`, `archived`,
`createdAt` and:

| Field               | Notes |
|---------------------|-------|
| `pendingTotal`      | Sum of the account's `PENDING` transactions (`0` when none); not part of `currentBalance` |
| `lastStatement`     | `CREDIT`: the latest statement with what is left to pay (see Statements); `null` otherwise or without one |
| `statementMissing`  | `CREDIT`: `true` when the latest closed period (closing date before today) has no statement yet (one closed up to 7 days early counts) |
| `statementBalance`  | Balance of `lastStatement` (`0` without one); kept for older clients |
| `loanPrincipalPaid` | `LOAN`: principal of the `POSTED` payments |
| `loanInterestPaid`  | `LOAN`: interest of the `POSTED` payments |

For a loan, what is left to pay is `-currentBalance`, and `pendingTotal` is the principal of its `PENDING` payments.

Deleting an account deletes its transactions, statements and loan payments. The other side of a transfer stays as an
incomplete transfer (it can only be deleted), and a loan payment made from a deleted account becomes `incomplete`.

### Statements (credit cards)

| Method   | Path                                                | Description |
|----------|-----------------------------------------------------|-------------|
| `GET`    | `/api/accounts/{accountId}/statements`              | The card's statements, newest closing date first |
| `GET`    | `/api/accounts/{accountId}/statements/suggestion`   | A prefilled statement to check against the bank. Query: `closingDate` (optional; default the most recent closing date before today) |
| `POST`   | `/api/accounts/{accountId}/statements`              | Add a statement |
| `PUT`    | `/api/accounts/{accountId}/statements/{id}`         | Replace a statement |
| `DELETE` | `/api/accounts/{accountId}/statements/{id}`         | Delete a statement |

Request body: `closingDate` (required, not in the future), `dueDate` (required, not before `closingDate`) and
`balance` (required, at most 2 decimals; the amount billed at closing, positive when owed). Only `CREDIT` accounts have
statements (`400`); a second statement with the same closing date is a `409`.

A statement stores only the balance billed. The response adds `paid` (the `POSTED` credits on the card posted after
the closing date and, when a newer statement exists, on or before its closing date), `remaining` (`balance − paid`,
never below 0) and `status`: `PAID` (nothing left), `PARTIAL` (something paid, not due yet), `DUE` (nothing paid, not
due yet) or `OVERDUE` (due date passed, something left). The suggestion's `balance` is the card's balance at the end of
the closing date and its `dueDate` the first payment due day after it.

### Loan payments

| Method   | Path                                                | Description |
|----------|-----------------------------------------------------|-------------|
| `GET`    | `/api/accounts/{accountId}/loan-payments`           | The loan's payments, newest first |
| `POST`   | `/api/accounts/{accountId}/loan-payments`           | Add a payment |
| `PUT`    | `/api/accounts/{accountId}/loan-payments/{id}`      | Replace a payment |
| `DELETE` | `/api/accounts/{accountId}/loan-payments/{id}`      | Delete a payment |

Request body:

| Field                | Type    | Required | Notes |
|----------------------|---------|----------|-------|
| `paymentDate`        | date    | Yes      | `YYYY-MM-DD`; not before the loan's `loanStartDate` |
| `postDate`           | date    | `POSTED` | Required for `POSTED`, not before `paymentDate`; ignored for `PENDING` |
| `status`             | enum    | Yes      | `PENDING`, `POSTED` (a payment takes a day or two: add it pending, then mark it posted) |
| `total`              | decimal | Yes      | > 0, at most 2 decimals |
| `interest`           | decimal | Yes      | 0 ≤ `interest` ≤ `total`, at most 2 decimals; principal = `total − interest` |
| `fromAccountId`      | UUID    | No       | The paying account: same currency, not a loan, not archived (unless the payment already uses it). Omit for a past payment already in that account's history |
| `interestCategoryId` | UUID    | No       | Category of the interest part |

The account must be a `LOAN` (no new payments once it is archived), and the principal of all its payments can't exceed
`loanAmount` (`400`, e.g. "Principal X is more than the remaining loan amount Y").

The money moves in transactions that carry the payment's `loanPaymentId`, all with its status and dates: a transfer of
the `total` from `fromAccountId` to the loan (without a paying account, one positive transaction on the loan), plus a
negative `interest` transaction on the loan (with `interestCategoryId`) when interest > 0. So the loan's balance rises
by the principal only. `PUT` replaces these transactions.

The response adds `principal`, `remaining` (`loanAmount` minus the principal of this and all earlier payments, pending
ones included), `paidPercent` (that principal as a share of `loanAmount`), `transferId`, and `incomplete`: `true` when
the paying account was deleted since, in which case the payment can only be deleted (`PUT` → `409`).

### Bills

| Method   | Path              | Description |
|----------|-------------------|-------------|
| `GET`    | `/api/bills`      | The user's recurring monthly bills, ordered by name |
| `POST`   | `/api/bills`      | Add a bill |
| `PUT`    | `/api/bills/{id}` | Replace a bill (`404` if it is gone) |
| `DELETE` | `/api/bills/{id}` | Delete a bill (always `204`) |

Request body: `name` (required, max 200, trimmed, unique per user ignoring case, else `409`), `dueDay` (required,
1–31; a day past the end of a month falls on its last day), `expectedAmount` (required, > 0, at most 2 decimals),
`currency` (required, 3-letter code, trimmed and stored upper-case) and `accountId` (optional paying account: one of
the user's own, not a loan, not archived unless the bill already uses it, in the bill's currency, else `400`; `PUT` without it clears
it). Deleting the paying account keeps the bill without one; changing its currency is a `409` while bills in the old
currency use it. Changing a bill's own currency is a `409` while expenses in the old currency are linked to it.
Deleting a bill keeps its linked expenses, unlinked.

An expense pays a bill through its `billId` (see [Transactions](#transactions)). The response adds the paid state,
computed in the caller's time zone (`X-Time-Zone` header):

| Field           | Description |
|-----------------|-------------|
| `status`        | `PAID`, `DUE` or `OVERDUE` (see below) |
| `paidThisCycle` | Sum of the linked expenses (posted and pending) dated in the current cycle, positive; a late payment for the missed cycle before is not included |
| `lastPaidDate`  | Date of the newest linked expense, or `null` |
| `nextDueDate`   | `DUE`: the next due date on or after today (a bill due today is still upcoming); `PAID`: next month's; `OVERDUE`: the missed due date |

A cycle runs from the day after the previous due date through the due date (a payment on the 3rd counts toward the
15th). Only the current cycle and the one before count: the one before is missed when nothing is dated in it; then the
current cycle's first payment, whatever its date, settles it late, and the others pay the current cycle; with none yet
the bill is `OVERDUE`. Otherwise a payment in the current cycle makes it `PAID`, else it is `DUE`. A missed month never
carries over; so after one late payment, a skipped next month isn't reported as overdue. Cycles due on or before the
day the bill was created, or its due day last changed, count as paid.

### Categories

| Method   | Path                   | Description                    |
|----------|------------------------|--------------------------------|
| `GET`    | `/api/categories`      | List current user's categories |
| `GET`    | `/api/categories/{id}` | Get one category               |
| `POST`   | `/api/categories`      | Create category                |
| `PUT`    | `/api/categories/{id}` | Update category                |
| `DELETE` | `/api/categories/{id}` | Delete category                |

Request body: `name` (required, max 200, trimmed, unique per user ignoring case, else `409`), `parentId` (optional, for nesting), `color` (optional,
max 50). The parent must be one of the user's own categories and not the category itself (else `400`).
Deleting a category deletes its child categories; transactions that used it become uncategorized.

### Transactions

| Method   | Path                     | Description                                                                               |
|----------|--------------------------|-------------------------------------------------------------------------------------------|
| `GET`    | `/api/transactions`      | Paged list. Query: `accountId`, `fromDate`, `toDate` (ISO dates), `page` (default `0`), `size` (default `20`). An unknown or other user's `accountId` gives an empty page |
| `GET`    | `/api/transactions/{id}` | Get one transaction                                                                       |
| `POST`   | `/api/transactions`      | Create transaction                                                                        |
| `PUT`    | `/api/transactions/{id}` | Update transaction (e.g. mark a pending one posted)                                       |
| `DELETE` | `/api/transactions/{id}` | Delete transaction                                                                        |

Request body:

| Field             | Type    | Required | Notes                   |
|-------------------|---------|----------|-------------------------|
| `accountId`       | UUID    | Yes      |                         |
| `categoryId`      | UUID    | No       |                         |
| `transactionDate` | date    | Yes      | `YYYY-MM-DD`            |
| `postDate`        | date    | `POSTED` | `YYYY-MM-DD`; required for `POSTED` and not before `transactionDate` (else `400`); ignored and stored as `null` for `PENDING` |
| `amount`          | decimal | Yes      | Signed: negative = money out (purchase), positive = money in (income, refund) |
| `currency`        | string  | Yes      | 3-letter code, trimmed and stored upper-case; must match the account's currency (else `400`) |
| `description`     | string  | No       | Max 500 chars; blank is stored as `null` |
| `merchant`        | string  | No       | Max 200 chars           |
| `status`          | enum    | Yes      | `PENDING`, `POSTED`     |
| `billId`          | UUID    | No       | The bill this expense pays: one of the user's bills (else `400`), only with a negative `amount` in the bill's currency (else `400`). `PUT` is a full replace: without it the bill is unlinked |

**Balance rules:** creating a `POSTED` transaction adds `amount` to the account's `currentBalance` (for every
account type, so a credit card purchase makes its balance more negative). Deleting a `POSTED` transaction reverses
it. Updating a transaction reverses the old version (if it was `POSTED`) and applies the new one (if it is `POSTED`),
which covers pending → posted, amount changes and moving to another account. `PENDING` transactions never change the
balance.

The response adds `transferId` and `counterpartAccountId` (the other side's account, `null` if it was deleted) for a
side of a transfer, `loanPaymentId` for a part of a loan payment, and `billId` for an expense that pays a bill. Those rows are changed only through
`/api/transfers` or the loan payment: `PUT` / `DELETE` of them here returns `409`. A transaction on a `LOAN` account
(new or moved there) is a `400`: money moves on a loan only through its payments.

### Transfers

| Method   | Path                  | Description |
|----------|-----------------------|-------------|
| `GET`    | `/api/transfers/{id}` | Get one transfer |
| `POST`   | `/api/transfers`      | Move money between two of your accounts |
| `PUT`    | `/api/transfers/{id}` | Update a transfer (both sides) |
| `DELETE` | `/api/transfers/{id}` | Delete a transfer (both sides) |

Request body: `fromAccountId`, `toAccountId` (required, different accounts in the same currency, not loans; an
archived account only if the transfer already uses it), `amount` (required, > 0, at most 2 decimals),
`transactionDate` (required), `postDate` (required for `POSTED`, not before `transactionDate`), `description`
(optional, max 500) and `status` (required).

A transfer is two transactions sharing its id: a negative one on the From account and a positive one on the To
account, with no category or merchant, so it isn't spending or income. When `POSTED` it moves both balances. The
response has the `amount` (positive), `currency`, both account and transaction ids (`null` for a side whose account was
deleted) and the shared fields. A transfer that lost a side can only be deleted (`PUT` → `409`); a transfer that pays a
loan is changed through its loan payment (`409` here).

### Actuator

`/actuator/health` (public; `503` when the DB is unreachable). `/actuator/info` is also exposed outside the `prod`
profile. In production Caddy publishes only the health check, as `https://zenmo.fyi/health` → `{"status":"UP"}`.

### 9. Backups

Every night at 08:30 UTC `zenmo-backup.timer` runs `backup/zenmo-backup.sh` on the server: `pg_dump` from the `postgres`
container, a check that the whole dump is readable, then `restic` encrypts it and uploads it to a private Backblaze B2
bucket. It keeps 7 daily, 4 weekly and 6 monthly backups, plus everything from the last 2 days. healthchecks.io sends an
alert when a run fails or doesn't happen. Up to 24 hours of data can be lost. Not in the backup: `.env` and
`/etc/zenmo-backup.env` (keep both in the password manager; **without `RESTIC_PASSWORD` the backups can't be read**).

The server's B2 key has no `deleteFiles` capability, so what restic deletes is only hidden, and the bucket's lifecycle
rule removes hidden files after 30 days. Somebody who takes over the server can't destroy the backups before that.

#### Setup

1. With the [B2 command line tool](https://www.backblaze.com/docs/cloud-storage-command-line-tools), create the bucket
   (its name must be unique across Backblaze) and the server's key. The last command prints the key ID and the key, once:

   ```bash
   b2 account authorize   # with the master application key
   b2 bucket create --lifecycle-rule \
     '{"daysFromHidingToDeleting": 30, "daysFromUploadingToHiding": null, "fileNamePrefix": ""}' <bucket> allPrivate
   b2 key create --bucket <bucket> zenmo-server listAllBucketNames,listBuckets,listFiles,readFiles,writeFiles
   ```

2. On healthchecks.io create a check with the cron schedule `30 8 * * *`, time zone UTC, grace time 1 hour.
3. Copy the files of `backup/` to the server and install them there:

   ```bash
   sudo apt update && sudo apt install restic curl
   sudo install -m 755 zenmo-backup.sh /usr/local/sbin/zenmo-backup
   sudo install -m 644 zenmo-backup.service zenmo-backup.timer /etc/systemd/system/
   sudo install -m 600 zenmo-backup.env.example /etc/zenmo-backup.env
   sudo nano /etc/zenmo-backup.env
   sudo systemctl daemon-reload
   ```

4. Create the repository (once), run the first backup, then turn the timer on:

   ```bash
   sudo bash -c 'set -a; . /etc/zenmo-backup.env; restic init'
   sudo systemctl start zenmo-backup; sudo journalctl -u zenmo-backup -n 50 --no-pager
   sudo systemctl enable --now zenmo-backup.timer
   ```

After a change of the script or the units, copy and install them again (not the env file).

#### Manual backup

Before each upgrade; the command returns when the backup is done and fails if it failed:

```bash
sudo systemctl start zenmo-backup
```

#### Restore

If `docker` needs `sudo` on the server, run everything below in a root shell (`sudo -i`): `sudo diff <(…)` doesn't work.

Get a dump out of the backups. `latest` can also be an ID from the list:

```bash
sudo bash -c 'set -a; . /etc/zenmo-backup.env; restic snapshots'
(umask 077; sudo bash -c 'set -a; . /etc/zenmo-backup.env; restic dump latest /zenmodb.dump' > zenmodb.dump)
```

To test it, restore into an empty throwaway PostgreSQL and compare the row counts with prod (make a backup just before,
so nothing has changed in between):

```bash
docker run -d --name restore-test -e POSTGRES_USER=zenmo -e POSTGRES_DB=zenmodb -e POSTGRES_PASSWORD=test postgres:19
until docker exec restore-test pg_isready -q -h 127.0.0.1; do sleep 1; done
docker exec -i restore-test pg_restore -U zenmo --exit-on-error -d zenmodb < zenmodb.dump

counts="select relname, (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from %I.%I',
  schemaname, relname), false, true, '')))[1] from pg_stat_user_tables order by 1"
diff <(docker exec zenmo-db psql -At -U zenmo -d zenmodb -c "$counts") \
     <(docker exec restore-test psql -At -U zenmo -d zenmodb -c "$counts") && echo "Row counts match"
docker rm -fv restore-test
```

To restore prod, from the directory of `docker-compose.yml`. **This replaces the current database**, so if it is still
readable, make a manual backup first (and restore by ID, since `latest` is then the new one):

```bash
docker compose stop ui api
docker compose exec -T postgres sh -c 'dropdb -U "$POSTGRES_USER" --force "$POSTGRES_DB"'
docker compose exec -T postgres sh -c 'createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
docker compose exec -T postgres sh -c 'pg_restore -U "$POSTGRES_USER" --exit-on-error -d "$POSTGRES_DB"' < zenmodb.dump
docker compose up -d
```

On a new server, first start only the database (`docker compose up -d --wait postgres`) and restore as above. Delete
`zenmodb.dump` afterwards: it is not encrypted.

#### Recover deleted backups

If the backups were deleted from a compromised server, revoke its key in the B2 console first. Then, within 30 days and
on another computer, copy the bucket as it was before that moment with [rclone](https://rclone.org/b2/) and a new
read-only key, and use the copy as the repository:

```bash
export RCLONE_B2_ACCOUNT=<key ID> RCLONE_B2_KEY=<key>
rclone copy --b2-version-at "2026-12-31 12:00:00" :b2:<bucket> ./zenmo-repo
restic -r ./zenmo-repo snapshots
```

### 10. Monitoring

[UptimeRobot](https://uptimerobot.com) requests `https://zenmo.fyi/health` from outside every 5 minutes and sends an
email when the site goes down and when it is up again. One request covers DNS, HTTPS, Caddy, the API and the database:

| Answer      | Meaning                                                                      |
|-------------|------------------------------------------------------------------------------|
| `200`       | Everything is up: `{"status":"UP"}`                                          |
| `502`       | Caddy is up, but the API is down or still starting                           |
| `503`       | The API is up, but can't reach the database                                  |
| No answer   | The server, DNS, HTTPS or Caddy (`ui` container) is down                     |

- The `503` takes about 5 s, so the monitor's timeout must be at least 10 s.
- An alert can take more than 5 minutes: up to 5 until the next check, then the re-checks and the email. The recovery
  email also waits for the next check. A shorter outage can be missed.
- Pause the monitor during an upgrade to avoid a false alert, and resume it afterwards.
- Not covered: a web UI that Caddy doesn't serve or that is broken in the browser, and the expiry date of the certificate
  (Caddy renews it by itself). The nightly backup has its own alert, see [Backups](#9-backups).

## Project structure

```
zenmo-back/
├── zenmo-app/          # Spring Boot API (Jetty), Dockerfile of the API image
├── zenmo-migrate/      # Standalone Flyway migration JAR + SQL migrations, Dockerfile of the migration image
├── backup/             # Nightly database backup: script, systemd units, settings example
├── Dockerfile          # symlink to zenmo-app/Dockerfile
└── Dockerfile.migrate  # symlink to zenmo-migrate/Dockerfile

zenmo-app/src/main/java/com/github/aliandr13/zenmo/
├── ZenmoApplication.java
├── account/          # Account, AccountType, controller, service, repository (+ JDBC), DTOs
├── auth/             # AuthController, AuthService, refresh tokens (+ JDBC repository), DTOs
├── category/         # Category, controller, service, repository (+ JDBC), DTOs
├── transaction/      # Transaction, TransactionStatus, controller, service, repository (+ JDBC), DTOs
├── transfer/         # Controller, service (a transfer = two transaction rows sharing transfer_id), DTOs
├── statement/        # Credit card statements: Statement, CreditCycle, controller, service, repository (+ JDBC), DTOs
├── loan/             # Loan payments: LoanPayment, controller, service, repository (+ JDBC), DTOs
├── bill/             # Recurring bills: Bill, BillCycle, controller, service, repository (+ JDBC), DTOs
├── email/            # Email outbox (+ JDBC repository), worker, renderers per email type
├── security/         # JWT, SecurityConfig, JwtAuthenticationFilter, AuthFacade, @CurrentUser
├── user/             # AppUser + JDBC repository
├── common/           # ApiError, ApiExceptionHandler, NotFoundException, ConflictException
└── utils/            # Collection / String / UUIDv7 helpers
```

## License

Unset (see root `pom.xml`).
