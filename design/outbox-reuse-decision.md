# Transactional Outbox Reuse Decision (DPP-49)

- **Status:** Proposed for review (architecture decision note for [DPP-49](https://rnair86.atlassian.net/browse/DPP-49))
- **Pilot Reference:** [DPP-6](https://rnair86.atlassian.net/browse/DPP-6) (`user-service` transactional outbox pilot, Done) — see [user-service-outbox-pilot.md](../docs/system-design/user-service-outbox-pilot.md)
- **Prerequisite Implementation Ticket:** [DPP-54](https://rnair86.atlassian.net/browse/DPP-54) — *Extract shared dpp-outbox module from user-service pilot*
- **Unblocks:** [DPP-9](https://rnair86.atlassian.net/browse/DPP-9) (`notification-preference-service`), [DPP-17](https://rnair86.atlassian.net/browse/DPP-17) (`payment-service`), [DPP-19](https://rnair86.atlassian.net/browse/DPP-19) (`course-service`), [DPP-22](https://rnair86.atlassian.net/browse/DPP-22) (`appointment-service`), [DPP-24](https://rnair86.atlassian.net/browse/DPP-24) (`test-service`)

---

## 1. Decision Summary

Extract the proven transactional outbox runtime from `user-service` into a **thin, opt-in shared Gradle module (`dpp-outbox`)** while keeping **table ownership (Flyway migrations), RabbitMQ credentials/configuration, and use-case transaction boundaries service-local**.

- **Zero new third-party dependencies:** `dpp-outbox` uses only libraries already managed by the Quarkus BOM and `dpp.kotlin-library` (`quarkus-hibernate-orm-panache-kotlin`, `quarkus-messaging-rabbitmq` / `com.rabbitmq:amqp-client`, `quarkus-narayana-jta`, `quarkus-rest-jackson`).
- **Incremental, collision-free rollout:** Because `dpp-outbox` is an explicit dependency (`implementation(project(":dpp-outbox"))`), non-migrated services and `notification-service` keep using `AbstractRabbitMqEventPublisher` without CDI `AmbiguousResolutionException`.
- **Architecture boundary:** Adoption adds no outbox runtime dependency to service `core` or `application` code; these layers use the `DomainEventPublisher` and `EventEnvelope` contracts. Application use cases currently import Jakarta CDI and JTA annotations. Moving framework wiring and transaction decorators into adapters remains the target of the separate framework-independence tickets.
- **Prerequisite before service migrations:** [DPP-54](https://rnair86.atlassian.net/browse/DPP-54) extracts `:dpp-outbox`, adds small operational hardening (configurable client name, per-row backoff, and bounded published-row cleanup), and migrates `user-service` onto `:dpp-outbox` before DPP-9, DPP-17, DPP-19, DPP-22, and DPP-24 begin.

---

## 2. Observed Pilot & Codebase Evidence

This section records **observed** behavior verified against the repository at commit `f59a50113bd92fad80dacfa2511ddf675db77457` and local Docker PostgreSQL 18 + RabbitMQ 4. **Proposed** changes for `dpp-outbox` are separated in Section 5.

### 2.1 Verification Run (Observed)

Local infrastructure was started with `docker compose -f local/docker-compose.infrastructure.yml up -d` and all six producer-service test suites were executed via:

```powershell
.\gradlew.bat :user-service:test :notification-preference-service:test :payment-service:test :course-service:test :appointment-service:test :test-service:test
```

Result: `BUILD SUCCESSFUL` (263 tests, 0 failures, 0 errors, 0 skipped across 47 suites):

| Module | Suites | Tests | Failures | Errors | Skipped | Outbox-Specific Suites |
|---|---:|---:|---:|---:|---:|---|
| `user-service` | 19 | 129 | 0 | 0 | 0 | `OutboxAtomicityTest` (8), `OutboxRelayTest` (4), `OutboxRelayBrokerTest` (4) |
| `notification-preference-service` | 6 | 26 | 0 | 0 | 0 | None yet (DPP-9) |
| `payment-service` | 4 | 21 | 0 | 0 | 0 | None yet (DPP-17) |
| `course-service` | 8 | 41 | 0 | 0 | 0 | None yet (DPP-19) |
| `appointment-service` | 6 | 24 | 0 | 0 | 0 | None yet (DPP-22) |
| `test-service` | 4 | 22 | 0 | 0 | 0 | None yet (DPP-24) |

### 2.2 Pilot Behavioral Evidence in `user-service` (Observed)

The `user-service` pilot comprises six small infrastructure classes totaling ~358 lines (`OutboxEventPublisher.kt`, `OutboxRepository.kt`, `OutboxRelay.kt`, `OutboxRelayScheduler.kt`, `OutboxSender.kt`, `RabbitMqOutboxSender.kt`) plus one Flyway migration (`V1.1.0__Create_outbox_events.sql`).

| Area | Observed Pilot Evidence |
|---|---|
| Transaction atomicity & rollback | `OutboxAtomicityTest` (8 tests): commit persists both business state and outbox row across all three flows (`user.student.registered`, `user.instructor.registered`, `user.status.changed`); forced rollback persists neither; calling `publish()` outside a transaction throws `TransactionalException` (caused by `TransactionRequiredException`) via `@Transactional(MANDATORY)`; JSON serialization failure marks the caller transaction for rollback (`rollbackOn = [JsonProcessingException::class]`). |
| Wire contract & broker confirm | `OutboxRelayBrokerTest` (4 tests): relayed messages match the exact JSON object produced by the prior direct publisher, with routing key = `eventType`, delivery mode `2` (persistent), content type `application/json`, and original `eventId`. |
| Broker outage & recovery | Stopping `TestRabbitProxy` fails each tick with `ConnectException`, keeps rows pending, increments `attempts`, and records `last_error = "ConnectException"`. A sender started while the broker is down fails in under 5s and recovers without restart. Restoring the proxy delivers the pending row once with zero stale buffered copies (3s watch) and works across a freshly constructed relay/sender. |
| SmallRye emitter failure modes | Pilot investigation against SmallRye 4.36.0 showed that a failed first connection is cached permanently, connection drops leave in-flight sends without ack/nack for 60+ seconds, and abandoned sends are buffered and delivered late after recovery (2 copies after 2 attempts, 3 after 3). Direct AMQP confirm-mode publishing (`RabbitMqOutboxSender`) eliminated all three issues. |
| Interrupted confirmation | `OutboxRelayTest`: when the broker confirms but `markPublished` fails before DB commit, the row remains pending and the next drain re-delivers the exact same `eventId`, `occurredAt`, and payload. |
| Concurrent relay safety | `OutboxRelayTest`: 4 concurrent relays draining 40 rows dispatched every row once (`maxConcurrentPerEvent == 1`, `maxConcurrentSends > 1`) via `FOR UPDATE SKIP LOCKED`. Removing `FOR UPDATE SKIP LOCKED` caused 160 sends for 40 rows. |
| Consumer replay idempotency | Confirmed in DPP-6/DPP-7: replaying a relayed `user.student.registered` event to `notification-preference-service` preserved user opt-outs and quiet hours. |
| PII-safe logging | `OutboxRelayTest`: log output contained `eventId` and exception class name only; no email, name, or exception message text appeared in logs or `last_error`. |
| Test isolation | `DisposableSchemaResource` isolates the pilot Quarkus tests to temporary PostgreSQL schemas; `DisposableExchangeResource` provides a throwaway topic exchange specifically for the broker tests. |

### 2.3 Adopting Service Codebase Evidence (Observed)

Inspection of all five adopting producer services and `notification-service` established:

1. **All publishing use cases are already `@Transactional`:** Every call to `eventPublisher.publish(...)` in `notification-preference-service`, `payment-service`, `course-service`, `appointment-service`, and `test-service` already executes inside an `@Transactional` use case method (including multi-event batch loops in `UpsertPreferencesUseCase`, `FindDueReminderInvoicesUseCase`, `MarkOverdueInvoicesUseCase`, `FindDueReminderAppointmentsUseCase`, and `FindDueReminderTestsUseCase`).
2. **All five currently extend `AbstractRabbitMqEventPublisher`:** Each service has a ~10-line `RabbitMqEventPublisher` bean wired to `mp.messaging.outgoing.dpp-events-out.*`.
3. **Mixed producer/consumer services:** `notification-preference-service` and `payment-service` also have `@Incoming` SmallRye RabbitMQ listeners (`user-events` and `course-enrollment-events`). They must retain `quarkus-messaging-rabbitmq` and their `mp.messaging.incoming.*` configuration when removing `mp.messaging.outgoing.dpp-events-out.*`.
4. **Database and broker isolation:** In `local/docker-compose.infrastructure.yml` and service `application.properties`, each service has its own PostgreSQL database (`identity`, `preferences`, `payment`, `course`, `appointment`, `test`, `notification`) and its own least-privilege RabbitMQ user (`application_user`, `preferences_user`, `payment_user`, `course_user`, `appointment_user`, `test_user`, `notification_user`), each permitted to write to `^dpp\.events$`.
5. **Scheduler dependency differs:** Only `payment-service`, `appointment-service`, and `test-service` include `quarkus-scheduler`; `user-service`, `course-service`, and `notification-preference-service` do not. Keeping `OutboxRelayScheduler` on a plain `ScheduledExecutorService` avoids adding `quarkus-scheduler` to services that do not need it.
6. **CDI discovery in `dpp-commons`:** `dpp-commons/src/main/resources/META-INF/beans.xml` enables CDI bean discovery for every service, and `notification-service` also implements `DomainEventPublisher` via `AbstractRabbitMqEventPublisher`.
7. **One service-specific hardcoded string in the pilot:** `RabbitMqOutboxSender.kt` currently hardcodes `factory.newConnection("user-service-outbox")`.

---

## 3. Evaluated Alternatives & Trade-Offs

| Option | Description | Pros | Cons / Risks | Verdict |
|---|---|---|---|---|
| **A. Opt-in `dpp-outbox` Gradle module** | Extract the 6 proven outbox classes into a dedicated `:dpp-outbox` module (`dpp.kotlin-library`, `META-INF/beans.xml`). Services opt in via `implementation(project(":dpp-outbox"))` and own their Flyway table and config. | Single source of truth for concurrency (`FOR UPDATE SKIP LOCKED`), AMQP confirms, reconnect retirement, and PII-safe logging; zero CDI conflicts in unmigrated services or `notification-service`; zero new third-party dependencies; fixes and hardening (backoff, cleanup) land once. | Adds one small internal Gradle module (`settings.gradle.kts` + ~15-line `build.gradle.kts`); requires one prerequisite ticket ([DPP-54](https://rnair86.atlassian.net/browse/DPP-54)) before migrations start. | **Selected** |
| **B. Put outbox beans in `dpp-commons`** | Place the 6 outbox classes directly in `dpp-commons`. | No new Gradle module. | `dpp-commons` has `META-INF/beans.xml` and is imported by all 7 services; an `@ApplicationScoped` `OutboxEventPublisher` would collide (`AmbiguousResolutionException`) with `RabbitMqEventPublisher` in unmigrated services and `notification-service` unless guarded by fragile build-time/lookup properties or per-service boilerplate subclasses. Also forces `dpp-commons` to pull JTA/Jackson/AMQP lifecycle dependencies for every module. | **Rejected** |
| **C. Documented copy-per-service pattern** | Keep no shared outbox code; each service copies the ~360 LOC from `user-service`. | Zero cross-module coupling; migrations can start immediately without a prerequisite ticket. | Duplicates ~360 LOC across 6 services (~2,160 LOC) of subtle transaction, locking, and AMQP confirm/reconnect logic. Any bug fix or hardening (backoff, cleanup, connection naming) must be ported and re-tested 6 times, inviting drift. | **Rejected** |
| **D. SmallRye emitter or Debezium CDC** | Reuse SmallRye emitter for relay, or adopt Debezium WAL CDC. | SmallRye avoids direct AMQP client; Debezium avoids polling. | SmallRye emitter is **disproved by pilot evidence** (cached failed first connection, 60s+ lost callback, late duplicate delivery). Debezium requires Kafka Connect / Debezium Server and WAL replication slots, violating the "cheap to run on day one" constraint. | **Rejected** |

---

## 4. Architecture & Ownership Boundaries

| Responsibility | Owner | Rationale |
|---|---|---|
| `DomainEventPublisher`, `EventEnvelope`, `RabbitTopology` | `dpp-commons` | Pure cross-cutting contracts shared by all services, including `core`/`application` layers. |
| `AbstractRabbitMqEventPublisher` | `dpp-commons` (transitional) | Retained until all producers migrate; safe to deprecate/remove once no service extends it. |
| `OutboxRow`, `OutboxRepository`, `OutboxEventPublisher`, `OutboxSender`, `RabbitMqOutboxSender`, `OutboxRelay`, `OutboxRelayScheduler` | `dpp-outbox` (opt-in module) | Service-agnostic infrastructure runtime shared only by services that declare `implementation(project(":dpp-outbox"))`. |
| `outbox_events` table & Flyway migration | Each adopting service | Preserves strict database/schema-per-service ownership; no shared DB or cross-schema access. |
| `dpp.outbox.*` configuration & RabbitMQ credentials | Each adopting service | Preserves least-privilege per-service broker accounts and independent tuning. |
| `@Transactional` use-case boundaries | Each adopting service | Business transaction atomicity belongs to the service's use-case boundary. |

---

## 5. Adoption Contract (Observed Baseline + Proposed Hardening)

Items marked **(Observed in DPP-6)** are already proven in `user-service`. Items marked **(Proposed for DPP-54)** are small, targeted additions to implement once in `:dpp-outbox` before producer migrations start.

### 5.1 Service-Local Table Ownership & Flyway DDL

Each adopting service creates `outbox_events` in its own database/schema via its next Flyway migration (for the five adopting services currently at `V1.0.0`, this is `V1.1.0__Create_outbox_events.sql`; `user-service` adds `V1.2.0` to append `next_attempt_at` and the updated indexes):

```sql
CREATE TABLE outbox_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(100) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    version VARCHAR(20) NOT NULL,
    source VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(100),
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    attempts INT NOT NULL DEFAULT 0,
    last_attempt_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(), -- Proposed for DPP-54
    last_error VARCHAR(200)
);

CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, id)
    WHERE published_at IS NULL;

CREATE INDEX idx_outbox_events_published
    ON outbox_events (published_at)
    WHERE published_at IS NOT NULL;
```

### 5.2 Transaction & Publisher Boundaries

- **(Observed in DPP-6; required for future adopters)** `OutboxEventPublisher` is the sole `DomainEventPublisher` bean in `user-service`. Its `publish(envelope)` method is annotated with `@Transactional(Transactional.TxType.MANDATORY, rollbackOn = [JsonProcessingException::class])`. Calling it without an active transaction fails fast (`TransactionalException` / `TransactionRequiredException`).
- **(Observed)** The pilot and the five future adopters currently place publishing calls inside `@Transactional` use cases. Only `user-service` currently writes outbox rows. **(Proposed for migrations)** Multi-event loops (e.g., `UpsertPreferencesUseCase`, scheduled reminder/overdue use cases) must insert all outbox rows in the same transaction as the domain mutations (`upsert`, `markReminderSent`, `markOverdue`). Preserve service-local transaction boundaries during adoption; the later adapter work must move these annotations out of application code without changing atomicity.
- Adopting services delete their local `RabbitMqEventPublisher` class and `mp.messaging.outgoing.dpp-events-out.*` properties. Services with `@Incoming` listeners (`notification-preference-service`, `payment-service`) keep `mp.messaging.incoming.*`.

### 5.3 Broker Confirmation & Wire Contract

- **(Observed in DPP-6)** `RabbitMqOutboxSender` uses the RabbitMQ AMQP Java client directly on a single confirm-mode channel (`confirmSelect()`), publishing persistent messages (`deliveryMode = 2`, `contentType = "application/json"`) to `dpp.events` with `routingKey = envelope.eventType`, waiting for `waitForConfirmsOrDie(confirmTimeoutMillis)`.
- **(Observed in DPP-6)** Automatic/topology recovery is disabled; on any exception or timeout the connection is closed and retired (`retire()`) so the next attempt reconnects cleanly and no failed send is buffered.
- **(Proposed for DPP-54)** Replace the hardcoded `"user-service-outbox"` connection name with `dpp.outbox.rabbitmq.client-name` (defaulting to `${quarkus.application.name:dpp-outbox}-outbox`).

### 5.4 Stable IDs & Delivery Semantics

- **(Observed in DPP-6)** `EventEnvelope.eventId` is generated once by the caller, persisted with a `UNIQUE` constraint, and reused verbatim on every relay retry. `occurredAt` is truncated to `ChronoUnit.MICROS` before insert so stored and relayed timestamps match.
- **(Observed in DPP-6)** Delivery is **at-least-once**: if the broker confirms a publish and the subsequent DB commit (`markPublished`) fails, the row stays pending and is re-sent with the same `eventId`, `occurredAt`, and `payload`. Downstream consumers must remain idempotent (as already verified for `notification-preference-service` in DPP-7 and `notification-service`'s `UNIQUE (source_event_id, user_id, channel)`).

### 5.5 Retry, Backoff, Head-of-Line Isolation, and Cleanup Behavior

- **(Observed in DPP-6 baseline)** `OutboxRelay.drain()` claims one pending row per short transaction (`QuarkusTransaction.requiringNew()`) with `FOR UPDATE SKIP LOCKED`, waits for broker confirmation, and either marks `published_at = now()` or increments `attempts` and records `last_error` (exception simple class name only, never payload or message text).
- **(Proposed for DPP-54 — Backoff & head-of-line isolation)** `claimNext()` filters `WHERE published_at IS NULL AND next_attempt_at <= now() ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`. On failure, `markFailed` sets `next_attempt_at = now() + backoff`, where `backoff = min(baseBackoff * 2^(attempts - 1), maxBackoff)` (default `base = 2s`, `max = 60s`). This prevents tight-loop reconnect storms during a broker outage and prevents a single poison row from permanently blocking newer rows.
- **(Proposed for DPP-54 — Retention cleanup)** `OutboxRelayScheduler` periodically deletes old published rows in bounded batches (`DELETE FROM outbox_events WHERE id IN (SELECT id FROM outbox_events WHERE published_at < ?1 LIMIT ?2)`), controlled by `dpp.outbox.cleanup.enabled` (default `true`), `dpp.outbox.cleanup.retention` (default `7d`), `dpp.outbox.cleanup.interval` (default `1h`), and `dpp.outbox.cleanup.batch-size` (default `500`).

### 5.6 Configuration Contract

Each adopting service configures `application.properties` with its existing least-privilege RabbitMQ user:

```properties
dpp.outbox.rabbitmq.host=${RABBITMQ_HOST:localhost}
dpp.outbox.rabbitmq.port=5672
dpp.outbox.rabbitmq.username=<service_rabbitmq_user>
dpp.outbox.rabbitmq.password=<service_rabbitmq_password>
dpp.outbox.rabbitmq.exchange=dpp.events
dpp.outbox.rabbitmq.client-name=<service-name>-outbox

dpp.outbox.relay.interval=2s
dpp.outbox.relay.confirm-timeout=10s
dpp.outbox.relay.batch-size=50
dpp.outbox.relay.backoff-base=2s
dpp.outbox.relay.backoff-max=60s

dpp.outbox.cleanup.enabled=true
dpp.outbox.cleanup.retention=7d
dpp.outbox.cleanup.interval=1h
dpp.outbox.cleanup.batch-size=500

%test.dpp.outbox.relay.enabled=false
```

### 5.7 Test Strategy

- **Unit tests (`core`/`application`):** Continue running plain JUnit 5 + fake/mock `DomainEventPublisher` with zero Quarkus or database startup.
- **Shared outbox runtime tests (`dpp-outbox` / `user-service`):** Cover `FOR UPDATE SKIP LOCKED` concurrency, interrupted confirmation replay, PII-safe logging, broker outage/recovery via `TestRabbitProxy`, backoff/head-of-line isolation, client name config, and bounded retention cleanup.
- **Per-service migration tests (DPP-9, DPP-17, DPP-19, DPP-22, DPP-24):** Each adopting service adds:
  1. Disposable PostgreSQL schema isolation (following `user-service`'s `DisposableSchemaResource` pattern) so tests never mutate shared dev tables.
  2. Atomicity tests covering commit and forced rollback for every publishing use case (including batch/scheduled use cases).
  3. Broker contract test (using a disposable exchange) verifying that at least one relayed event per service event type matches the expected routing key, `eventId`, persistence (`deliveryMode = 2`), and JSON payload contract.

---

## 6. Per-Service Migration Map & Prerequisites

**Prerequisite:** Complete [DPP-54](https://rnair86.atlassian.net/browse/DPP-54) first. None of the five downstream migrations below should duplicate outbox runtime code.

| Ticket | Service | DB / RabbitMQ User | Outbound Events | Publishing Use Cases (All Already `@Transactional`) | Keep `@Incoming`? |
|---|---|---|---|---|---|
| [DPP-9](https://rnair86.atlassian.net/browse/DPP-9) | `notification-preference-service` | `preferences` / `preferences_user` | `preference.updated` | `UpsertPreferencesUseCase` (multi-event loop), `TogglePreferenceUseCase` | Yes (`user-events`); DPP-28 rollout gate below |
| [DPP-17](https://rnair86.atlassian.net/browse/DPP-17) | `payment-service` | `payment` / `payment_user` | `payment.invoice.created`, `payment.received`, `payment.reminder.due`, `payment.overdue` | `CreateInvoiceUseCase` (also called by `GenerateInvoiceOnEnrollmentUseCase`), `RecordPaymentUseCase`, `FindDueReminderInvoicesUseCase`, `MarkOverdueInvoicesUseCase` | Yes (`course-enrollment-events`) |
| [DPP-19](https://rnair86.atlassian.net/browse/DPP-19) | `course-service` | `course` / `course_user` | `class.batch.created`, `class.session.scheduled`, `class.session.rescheduled`, `class.session.cancelled`, `course.enrollment.created`, `course.enrollment.withdrawn` | `CreateClassBatchUseCase`, `ScheduleSessionUseCase`, `RescheduleSessionUseCase`, `CancelSessionUseCase`, `EnrollStudentUseCase`, `WithdrawEnrollmentUseCase` | No; DPP-14 rollout gate below |
| [DPP-22](https://rnair86.atlassian.net/browse/DPP-22) | `appointment-service` | `appointment` / `appointment_user` | `appointment.created`, `appointment.rescheduled`, `appointment.cancelled`, `appointment.reminder.due` | `BookAppointmentUseCase`, `RescheduleAppointmentUseCase`, `CancelAppointmentUseCase`, `FindDueReminderAppointmentsUseCase` | No |
| [DPP-24](https://rnair86.atlassian.net/browse/DPP-24) | `test-service` | `test` / `test_user` | `test.scheduled`, `test.rescheduled`, `test.cancelled`, `test.result.published`, `test.reminder.due` | `ScheduleTestUseCase`, `RescheduleTestUseCase`, `CancelTestUseCase`, `RecordTestResultUseCase`, `FindDueReminderTestsUseCase` | No |

**Service-specific rollout gates:**

- **DPP-19 / course-service:** DPP-14 (one invoice per enrollment) must be complete before enrollment-event retries are enabled in a shared deployment. Replay a relayed `course.enrollment.created` event and verify exactly one invoice exists for that enrollment.
- **DPP-9 / notification-preference-service:** Coordinate rollout with DPP-28 (revision-aware preference updates). Enable consumer revision checks before producer retries/backoff. Deliver an older enable event after a newer opt-out and verify the cached preference and notification delivery remain disabled. Registration replay coverage from DPP-7 does not cover this path.

**Concrete adoption checklist for each migration ticket:**
1. Add `implementation(project(":dpp-outbox"))` to `<service>/build.gradle.kts`.
2. Add `V1.1.0__Create_outbox_events.sql` using the DDL in Section 5.1.
3. Add `dpp.outbox.*` and `%test.dpp.outbox.relay.enabled=false` to `<service>/src/main/resources/application.properties` and remove `mp.messaging.outgoing.dpp-events-out.*`.
4. Delete `<service>/.../infrastructure/messaging/RabbitMqEventPublisher.kt`.
5. Add atomicity (commit + rollback) and disposable-exchange contract tests per Section 5.7, and run the service's full Gradle test suite against local Docker infrastructure.

*Note on `notification-service`:* `notification-service` also publishes `notification.sent` / `notification.failed` via `AbstractRabbitMqEventPublisher`, but is outside the P1 outbox rollout scope. Because `:dpp-outbox` is opt-in, `notification-service` is unaffected and can adopt `:dpp-outbox` later using the same checklist.

---

## 7. Residual Risks & Known Limitations

- **In-flight broker drop mid-publish:** The pilot tested broker unavailability via proxy stop between ticks; a TCP drop mid-`basicPublish` relies on `waitForConfirmsOrDie(confirmTimeout)` + `retire()` and should be exercised in DPP-54 if practical.
- **Unroutable messages:** Publishing without AMQP `mandatory=true` means RabbitMQ confirms messages even if no queue binding matches. Today all event prefixes (`user.#`, `class.#`, `course.enrollment.#`, `appointment.#`, `test.#`, `payment.#`, `preference.updated`) have durable bindings in `local/rabbitmq/definitions.json`.
- **Ordering across concurrent relays:** `FOR UPDATE SKIP LOCKED` guarantees single-in-flight delivery per row, not strict global ordering across multiple service replicas. The current notification preference cache overwrites values on arrival and is vulnerable to stale events. DPP-28 must make it reject older revisions before DPP-9 enables retries or backoff in a shared deployment. DPP-7 protects registration replay, not preference update ordering.
- **DB connection hold time during broker slowness:** Each relay tick holds one DB connection for up to `confirm-timeout` (default `10s`) while waiting for broker confirmation. Keeping `confirm-timeout` bounded and using per-row backoff limits connection pressure during outages.
