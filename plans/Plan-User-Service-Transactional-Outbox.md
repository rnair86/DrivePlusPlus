# Plan: Pilot a PostgreSQL transactional outbox in user-service (DPP-6)

## Brief Description

`user-service` hands events to the RabbitMQ emitter directly. A rolled-back write can still emit an event, and a committed write loses its event when the broker is unavailable. Pilot a PostgreSQL outbox for the three operations that publish today: student registration (`user.student.registered`), instructor registration (`user.instructor.registered`) and account status change (`user.status.changed`). The business change and its outbox row commit in one transaction, and a scheduled relay publishes committed rows with broker confirmation. DPP-7 (replay-safe preference seeding) is already merged, so retries are safe to enable. DPP-49 owns the later decision on sharing the implementation, so nothing is extracted into `dpp-commons`.

## Implementation Strategy

1. Migration `V1.1.0__Create_outbox_events.sql`: table `outbox_events` with a `BIGINT` identity `id` (relay order), `event_id UUID` unique, the existing envelope fields (`event_type`, `occurred_at`, `version`, `source`, `correlation_id`), `payload JSONB`, and bookkeeping (`created_at`, `published_at`, `attempts`, `last_attempt_at`, `last_error`). A partial index covers unpublished rows.
2. Keep the application layer unchanged in shape. The use cases already call `DomainEventPublisher.publish(EventEnvelope)`. A new `OutboxEventPublisher` (infrastructure) becomes the only `DomainEventPublisher` bean. It serializes the payload to JSON and inserts a row in the caller's transaction. It is annotated `@Transactional(MANDATORY)` so a call outside a transaction fails loudly instead of silently losing atomicity. `occurredAt` is truncated to microseconds at record time so the stored value equals what is later sent.
3. Transactions: `RegisterStudentUseCase` already has `@Transactional`. Add it to `RegisterInstructorUseCase.execute` and `UpdateAccountStatusUseCase.execute`. `UserResource.updateStatus` keeps its existing `@Transactional`.
4. `RabbitMqEventPublisher` (a direct `DomainEventPublisher`) is replaced by `RabbitMqOutboxSender`, which wraps the same `dpp-events-out` emitter, keeps the routing key equal to the event type, and returns a `CompletableFuture` completed by the message ack or nack. Set `publish-confirms=true` on the channel so an ack means the broker confirmed the publish (verified in the connector source: `RabbitMQMessageSender` acks after `publishConfirm`).
5. `OutboxRelay.drain()`: loop up to a batch size. Each iteration runs in its own short transaction (`QuarkusTransaction.requiringNew`): `SELECT ... WHERE published_at IS NULL ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`, rebuild the envelope from the stored columns (original `eventId`), send, wait for the confirmation with a timeout, then set `published_at`. On failure or timeout, increment `attempts`, store only the exception class name in `last_error`, commit, and stop the batch. One row per transaction keeps lock time short and limits the duplicate window after a crash to one row. Concurrent relays skip rows another relay holds, which gives the "do not normally dispatch in parallel" guarantee. A crashed relay drops its connection and PostgreSQL releases the lock, so no lease tuning is needed.
6. A send that times out is abandoned and sent again on a later tick. Evidence from the broker test: after the connection dropped, the connector logged `Failed to publish message: Not connected` and never acked or nacked the in-flight message, even 60 seconds after reconnect. An earlier design that waited on the previous unconfirmed send would block forever, so it was removed. A stale copy that does reach the broker later carries the same event ID.
7. `OutboxRelayScheduler`: a single-thread `ScheduledExecutorService` started on `StartupEvent` and stopped on `ShutdownEvent`, `scheduleWithFixedDelay` so ticks never overlap within one instance. Settings: `dpp.outbox.relay.enabled` (default true), `interval` (2s), `confirm-timeout` (10s), `batch-size` (50). `quarkus-scheduler` is not a dependency of user-service, and the ticket scopes `build.gradle.kts` to "if existing dependencies suffice", so no dependency is added.
8. Logging: event ID, event type and exception class only. Never the payload, and no exception message (serialization errors can echo payload text).
9. Tests (`@QuarkusTest` against local PostgreSQL and RabbitMQ):
   - Atomicity for all three flows: success commits the business row and exactly one outbox row; a forced rollback after the use case call persists neither.
   - Real broker: a temporary queue bound to `dpp.events` receives the relayed message; assert routing key, `eventId`, envelope fields and payload match the original contract.
   - Broker unavailable and recovery: a TCP proxy between the app and RabbitMQ (test profile) is stopped, the row stays pending with `attempts` incremented, the proxy is restarted, and both the same relay and a fresh relay instance deliver the same `eventId`. Log hygiene is a separate test with a capturing log handler.
   - Interrupted confirmation: send succeeds at the broker but the commit marking the row published is lost; the next drain redelivers with the same `eventId`. Replay through the real `notification-preference-service` seeding path is covered by DPP-7 tests; here a duplicate delivery carries identical event ID and payload, and the DPP-7 insert-if-absent behavior is re-confirmed by running that module's tests.
   - Concurrent relay protection: several relay instances over one pending set with a counting sender; each event is sent exactly once.
10. Docs: update `driving-school-system-design.md` (pilot and related naming only) and add a concise `docs/system-design/user-service-outbox-pilot.md` with observed retry behavior and the facts DPP-49 needs.

## Impacted Services

- `user-service`: `RegisterInstructorUseCase`, `UpdateAccountStatusUseCase` (transaction boundary), new `infrastructure/outbox` package, `RabbitMqEventPublisher` replaced, `application.properties` (publish confirms, relay settings, test overrides), Flyway migration `V1.1.0`, tests.
- PostgreSQL `identity` database: new table `outbox_events`.
- RabbitMQ: no topology change. Same exchange `dpp.events`, same routing keys, same envelope. Channel gains `publish-confirms=true`.
- Docs: system design document and a new pilot note.
- Not touched: `dpp-commons`, `notification-preference-service` code, every other service, API contracts.

## Architecture Justification

- Implementing the existing `DomainEventPublisher` port as the outbox writer keeps use cases and their tests almost unchanged and moves the behavior change into infrastructure, where it belongs. A new application-level API would be a bigger change with no benefit for three call sites.
- `FOR UPDATE SKIP LOCKED` in a short per-row transaction is the smallest correct coordination for PostgreSQL. A lease column needs expiry tuning and an extra write. An advisory-lock singleton relay would serialize all replicas behind one. Polling the table avoids CDC infrastructure that does not fit "cheap to run on day one".
- Reusing the emitter with `publish-confirms=true` keeps the current connector, credentials and exchange. Replacing it with a raw AMQP client would give tighter timeout control but expands scope. The connector can lose or late-deliver an unconfirmed message; this is handled by timeout and resend with the same event ID, and recorded as a finding for DPP-49.
- A plain scheduled executor avoids a new dependency. It is straightforward to swap for `@Scheduled` later if DPP-49 chooses to add the scheduler extension in a shared component.
- Ordering is by insertion id within one relay, not guaranteed across concurrent relays. Existing consumers do not depend on cross-event ordering. Recorded in the pilot note.

## Risk Assessment

- At-least-once delivery: an ack lost between broker confirm and the database commit repeats delivery with the same event ID. The only registration consumer is idempotent after DPP-7. Other consumers of `user.status.changed` (notification-service) must tolerate duplicates, noted in the pilot note.
- A timed-out send can still reach the broker later, in addition to a later retry. Duplicates carry the same event ID. During a long outage each tick can queue one more attempt in the connector. The tick interval plus confirm timeout (about 12 seconds) bounds this to roughly 300 attempts per hour per relay; a per-row backoff is a DPP-49 input.
- Head-of-line blocking: the relay stops at the first failing row, so one permanently failing row delays later rows. Acceptable for the pilot; recorded for DPP-49 (needs a retry cap or per-row backoff in a shared design).
- Unroutable messages: a confirm does not prove a queue received the message (no mandatory flag). The existing topology binds `user.#` and the preference queue, so routing exists today. Recorded.
- Table growth: published rows are never deleted in the pilot. A retention job is a DPP-49 input.
- The write transaction now includes an extra insert; payload serialization failure would roll back the business change. Payloads are plain data classes, so this is low risk.
- Security: payloads contain email and names (already sent today). They are never logged, and `last_error` stores a class name only.
- Instant precision: `occurredAt` is truncated to microseconds to match PostgreSQL `timestamptz`. The change is below observable relevance and is applied before the row is written.
- Test environment: tests need local PostgreSQL and RabbitMQ (`docker compose -f local/docker-compose.infrastructure.yml up -d`). The proxy test resource avoids stopping the shared broker.
- Pre-existing Windows/Gradle configuration-cache behavior may affect `gradlew build`; any failure unrelated to this change is reported as is.

### Transaction review verification

- [x] Reproduce an encoding failure in the outbox writer and check the status of the caller's transaction. The transaction stayed active after Jackson rejected a self-referencing payload.
- [x] Make encoding failures roll back the transaction and verify the regression test. All eight atomicity tests and user-service Spotless checks passed.
- [x] Verify that PostgreSQL preserves the two distinct instants in an overlapping daylight saving hour. Both instants round-tripped unchanged with the test JVM set to America/New_York.

## Execution Checklist

- [x] Read ticket (DPP-005 section), AGENTS.md, design doc, existing user-service code and connector source
- [x] Create topic branch from origin/main (excludes DPP-5)
- [x] Add Flyway migration `V1.1.0__Create_outbox_events.sql`
- [x] Add `OutboxRepository` (native SQL: insert, claim with SKIP LOCKED, mark published, mark failed)
- [x] Add `OutboxEventPublisher` (mandatory transaction) and remove direct `DomainEventPublisher` bean
- [x] Add `RabbitMqOutboxSender` returning a confirmation future and enable `publish-confirms`
- [x] Add `OutboxRelay` with per-row transaction, timeout, failure bookkeeping
- [x] Add `OutboxRelayScheduler` and relay configuration
- [x] Add `@Transactional` to instructor registration and account status use cases
- [x] Update existing tests broken by the publisher change
- [x] Test: atomic commit and rollback for student registration
- [x] Test: atomic commit and rollback for instructor registration
- [x] Test: atomic commit and rollback for account status change
- [x] Test: real broker confirmation, routing key, event ID and envelope contract
- [x] Test: broker unavailable, pending retained, recovery delivers original event ID
- [x] Test: interrupted confirmation redelivers same event ID
- [x] Test: concurrent relays dispatch each row once
- [x] Verify no payload appears in logs
- [x] Update system design document and add the pilot note with observed behavior
- [x] Run `.\gradlew.bat :user-service:test :notification-preference-service:test`
- [x] Run `.\gradlew.bat build`
- [x] Run `git diff --check`
- [x] Commit locally and report branch, SHA, worktree path, checks and residual gaps

## Test Isolation Fix (follow-up)

Root cause: `OutboxRelayTest` and `OutboxRelayBrokerTest` drained ALL pending rows in the shared `identity` database in `@BeforeEach`, the first through the real sender. That published unrelated rows to the shared broker and `dpp.events`, reaching durable consumer queues.

- [x] Add a test resource that creates a disposable PostgreSQL schema per test profile, migrates it with Flyway, and drops it on stop
- [x] Add a test resource that declares a disposable topic exchange for the broker test and deletes it on stop
- [x] Point `OutboxRelayTest` at the disposable schema and remove its global pre-drain through the real sender
- [x] Point `OutboxRelayBrokerTest` at the disposable schema and test exchange (probe binds there) and remove its global pre-drain
- [x] Capture shared DB and queue baselines, run the relay tests, show both unchanged
- [x] Run `.\gradlew.bat :user-service:test :notification-preference-service:test build`
- [x] Run `git diff --check`
- [x] Commit on the existing branch and report SHA and evidence

## Publisher Recovery, Persistence and Full-Suite Isolation (follow-up 2)

Root causes (evidence from the SmallRye 4.36.0 connector source): `OutgoingRabbitMQChannel` caches a null client after an initial connection failure, so a cold-start broker outage is never recovered by the injected emitter; the connector buffers sends that the relay already abandoned and delivers them later on recovery (stale duplicates); messages carry no delivery mode, so the broker treats them as transient. The standard Quarkus tests also share the `identity` schema with the developer's data.

Approach: replace the emitter-based `RabbitMqOutboxSender` with a service-local sender on the `com.rabbitmq.client` API that is already on the classpath (no new dependency). It reads the same `mp.messaging.outgoing.dpp-events-out.*` settings, keeps one connection and confirm-mode channel, sends synchronously with a bounded connect and confirm wait, and on any failure closes and discards the connection and channel so the next attempt starts fresh. Nothing is buffered, so an abandoned send cannot reappear later. The body is `Json.encode(envelope)` (what the connector wrote), content type `application/json`, routing key equal to the event type, delivery mode 2. The channel stays declared in `application.properties` for config only; the emitter is no longer injected. Standard `@QuarkusTest` classes use the disposable schema through a shared test profile.

- [x] Update this plan checklist before code or tests
- [x] Replace emitter sender with resettable raw-client sender (bounded connect/confirm, retire failed connection, persistent, same JSON/routing/exchange)
- [x] Remove the now unused emitter channel wiring and keep config keys used by the sender
- [x] Test: cold start with broker unreachable fails bounded, then a fresh send succeeds after recovery
- [x] Test: failed attempts during an outage leave no buffered stale sends after recovery (exactly one copy delivered)
- [x] Test: persistent delivery mode, content type and full event contract on the recovered message
- [x] Adapt existing broker tests (duplicate expectations) to the new sender
- [x] Make all standard user-service `@QuarkusTest` classes use a disposable schema without deleting shared rows
- [x] Capture shared DB baseline, run the full user-service suite, show shared rows unchanged
- [x] Update system design and pilot docs with observations and gaps
- [x] Run targeted tests, then `.\gradlew.bat :user-service:test :notification-preference-service:test build`
- [x] Run `git diff --check`
- [x] Commit locally and report SHA

Commands and observations:

- `.\gradlew.bat :user-service:test --tests '*OutboxRelayBrokerTest' --tests '*OutboxRelayTest'`: passed. The outage ticks failed with `ConnectException`; recovery delivered exactly one persistent copy.
- `.\gradlew.bat :user-service:spotlessApply`, then `.\gradlew.bat :user-service:test :notification-preference-service:test build`: BUILD SUCCESSFUL. `git diff --check`: clean.
- Shared state captured before and after the full run with `docker exec dpp_postgres psql` and `rabbitmqctl list_queues`: user_accounts 15, outbox_events 12 (max id 315), all queue depths identical, no leftover `outbox_test_*` schemas.
- Gap: the in-flight drop case is not simulated mid-publish; `OutboxRelay` source is unchanged and `OutboxEventPublisher`, `OutboxRepository`, `OutboxAtomicityTest` were not edited.

## Relay test order

- [x] Run the relay tests after a registration API test to reproduce the shared-schema failure. The failing sender claimed the leftover `user.student.registered` row.
- [x] Give the fake-sender relay tests their own schema lifecycle and rerun the same order. All five targeted tests passed.
- [x] Remove temporary ordering controls, then run the full build and check the final diff. The Gradle build and `git diff --check` passed.

## Pull request preparation

- [x] Integrate the current `origin/main` into the outbox branch and preserve the login changes and CI workflow.
- [x] Run User Service tests and the full Gradle build on the combined branch. Both passed with one Gradle worker after the parallel attempt hit the local Windows paging-file limit.
- [x] Verify the diff and push the reviewed branch for its pull request.
