# Drive Plus Plus

Drive Plus Plus is a driving-school management platform. It covers the day-to-day work of the school: people, courses, lessons, tests, payments, and the notifications around them.

Each area is its own service. Services share nothing but a Postgres instance and a RabbitMQ broker, so the system can stay small on one machine and grow later without a rewrite.

## Features

- Register students and instructors, and sign in.
- Create courses, class batches, and sessions. Enroll a student in a batch.
- Book one-to-one lessons against an instructor's availability. Reschedule, cancel, and complete them.
- Schedule mock and official tests, reschedule them, and record a result.
- Raise an invoice when a student enrolls. Record partial payments, mark overdue invoices, and cancel unpaid ones.
- Keep each person's notification preferences, and send email when a relevant event happens.

Email delivery is a local stub. It records a successful send and does not call a mail provider.

## Tech stack

- Kotlin on Quarkus, using virtual threads and blocking JDBC rather than the reactive stack.
- PostgreSQL, one database per service. Flyway migrates each database on startup.
- RabbitMQ topic exchange `dpp.events` for anything that is not a direct read.
- Gradle, with a shared convention plugin in `build-logic`. Shared types live in `dpp-commons`.

Inside a service, `core` and `application` do not import the framework. REST, JPA, and messaging stay in `web` and `infrastructure`.

## How it works

A client calls one service over HTTP. That service writes its own database and, when something else needs to know, publishes an event. The routing key is the event type, for example `course.enrollment.created`. Consumers bind their own queues, so each service gets its own copy of a message.

Typical flow:

1. Registering a student publishes `user.student.registered`. The preference service seeds that student's email preferences. The notification service sends a welcome email.
2. Enrolling the student publishes `course.enrollment.created`. The payment service creates an invoice due in 14 days.
3. Booking a lesson, scheduling a test, or recording a payment publishes its own event. The notification service emails the people named on that event, unless their preference for it is off.
4. Appointment, test, and payment services each run an hourly job that publishes reminder and overdue events. Those go through the same notification path.

Changing a preference publishes `preference.updated`. The notification service keeps a local copy and does not ask the preference service at send time.

## Services

| Service | Port | Database | Responsibility |
|---|---|---|---|
| user-service | 11080 | identity | Students, instructors, login |
| course-service | 11081 | course | Courses, batches, sessions, enrollment |
| appointment-service | 11082 | appointment | Availability and lessons |
| test-service | 11083 | test | Test schedules and results |
| payment-service | 11084 | payment | Invoices and payments |
| notification-preference-service | 11085 | preferences | Per-user, per-event email preferences |
| notification-service | 11086 | notification | Templates, delivery log, outbound email |

HTTP APIs are under `/api/v1/`.

## Local setup

From the repo root, start Postgres and RabbitMQ:

```shell
docker compose -f local/docker-compose.infrastructure.yml up -d
```

If your RabbitMQ volume predates the fixed broker hostname, read [node identity](local/rabbitmq/node-identity.md) before `up`, or queued messages become invisible.

Postgres listens on `localhost:11432`. RabbitMQ listens on `11672`, and its management UI is on `http://localhost:11673`. Database names, users, and the broker accounts are in `local/docker-compose.infrastructure.yml` and `local/rabbitmq/definitions.json`. Each service's `application.properties` points at its own database and broker user.

If the Postgres databases are missing, the data volume may have been created while the init script still had CRLF line endings. First confirm `git ls-files --eol local/db-bootstrap/init.sh` shows `w/lf`. If it shows `w/crlf`, refresh the file first (PowerShell): `Remove-Item local/db-bootstrap/init.sh; git checkout -- local/db-bootstrap/init.sh`. Then recreate only the Postgres volume, which erases all Postgres data and leaves RabbitMQ alone:

```shell
docker compose -f local/docker-compose.infrastructure.yml down
docker volume rm local_pgdata
docker compose -f local/docker-compose.infrastructure.yml up -d
```

Run one service:

```shell
./gradlew :user-service:quarkusDev
```

Replace `user-service` with any module in the table. Flyway applies that service's migrations on startup.

Build and test everything:

```shell
./gradlew build
```

The tests use the local Postgres and RabbitMQ from the compose file, so those containers need to be up.

Run every service and the office app in Docker against that Postgres and RabbitMQ. The services keep the same ports:

```shell
./gradlew quarkusBuild -x test
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend build
docker compose -f local/docker-compose.services.yml up -d --build
```

With the Traefik gateway up (below), the office app is at http://office.localhost:11000.

`gradlew :user-service:quarkusDev` still uses `localhost`. The containers use the Postgres and RabbitMQ hostnames on the infrastructure network.

## End-to-end tests

Start infrastructure first, because the service compose file joins its external network. The course relay is off by default, and the enrollment and session flows time out without it. Use the admin account of that database. Bootstrap credentials create an admin only when the account table is empty.

```shell
docker compose -f local/docker-compose.infrastructure.yml up -d
./gradlew quarkusBuild -x test
COURSE_OUTBOX_RELAY_ENABLED=true docker compose -f local/docker-compose.services.yml up -d --build user-service course-service payment-service notification-service notification-preference-service
./gradlew :e2e-tests:e2eTest -Pe2e.adminEmail=... -Pe2e.adminPassword=...
```

`:e2e-tests:build` does not run these tests.

The office app has its own browser tests. They need the gateway below, the `office` container, the services above with the course relay on, Bun, an installed Chrome and an admin account:

```shell
E2E_ADMIN_EMAIL=... E2E_ADMIN_PASSWORD=... pnpm --dir frontend --filter office e2e
```

`DPP_BOOTSTRAP_ADMIN_EMAIL=... DPP_BOOTSTRAP_ADMIN_PASSWORD=... pnpm --dir frontend --filter office seed` creates a sample course, instructor and batch. The enrol page lists only the first 50 active courses, so the tests need the sample course among them.

Put Traefik in front of those containers:

```shell
docker compose -f local/docker-compose.gateway.yml up -d
```

API calls go to `http://localhost:11000`. The path is the same path each service already serves, for example `http://localhost:11000/api/v1/auth/login`. Traefik's route list is at `http://localhost:11088/dashboard/`. Swagger UI stays on each service port.
