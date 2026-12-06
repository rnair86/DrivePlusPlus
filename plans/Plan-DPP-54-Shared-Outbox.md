# Plan: DPP-54 Extract Shared dpp-outbox Module

## Brief Description

Extract the transactional outbox runtime proven in `user-service` (DPP-6) into an opt-in Gradle module `:dpp-outbox`, add the operational hardening selected in DPP-49 (lossless payload round-trip, per-row failure-time backoff, configurable AMQP client name, bounded published-row cleanup, a service-supplied pre-publish eligibility boundary with a terminal suppressed outcome), and migrate `user-service` to consume the module with no local outbox classes left. Other producer migrations (DPP-9, 17, 19, 22, 24) are out of scope.

## Implementation Strategy

1. New module `dpp-outbox` (`dpp.kotlin-library` + Kotlin all-open on `ApplicationScoped`, `META-INF/beans.xml`, explicit Quarkus BOM import as `dpp-commons` does). Package `com.rnair.drivingplusplus.outbox`. Only APIs already in the platform are used (arc, hibernate-orm, narayana-jta, jackson, AMQP client, Vert.x JSON).
2. Move `OutboxRow`, `OutboxRepository`, `OutboxEventPublisher`, `OutboxSender`, `RabbitMqOutboxSender`, `OutboxRelay`, `OutboxRelayScheduler`; delete the user-service copies and depend on `:dpp-outbox`.
3. Payload: rehydrate stored JSON as a `JsonNode` read with `USE_BIG_DECIMAL_FOR_FLOATS` instead of `Map<String, Any?>`, keeping `Json.encode(envelope)` as the wire serializer.
4. Backoff: `markFailed` sets `next_attempt_at = clock_timestamp() + least(base * 2^least(attempts, 20), max)` in SQL (failure-recording time, bounded exponent). `claimNext` skips rows whose `next_attempt_at` is in the future. A drain still stops at its first failure (protects against hammering an outage); later ticks skip the backed-off row and progress newer rows.
5. Eligibility: `OutboxEligibility` interface with an `@DefaultBean` that always sends. It runs in the claim transaction before the send. A `SUPPRESS` result calls `markSuppressed` (new nullable `suppressed_at` column, terminal, never marked published). An exception from the check is recorded as a failure with backoff.
6. Cleanup: `OutboxCleanup` deletes published and suppressed rows older than `dpp.outbox.cleanup.retention` in bounded batches, each in its own transaction. `OutboxRelayScheduler` runs it on a separate single-thread executor so a stalled broker cannot delay it.
7. Client name: `dpp.outbox.rabbitmq.client-name`, default `${quarkus.application.name:dpp-outbox}-outbox`.
8. Flyway `V1.2.0` in user-service: add `next_attempt_at` and `suppressed_at`, drop and recreate the pending index (`next_attempt_at, id`), add published and suppressed cleanup indexes. Pending rows and event IDs are untouched.
9. Tests move/extend in `user-service` (owning suite) plus plain unit tests in `dpp-outbox`; CI path filter and design docs updated.

## Impacted Services

- New: `dpp-outbox` module, `settings.gradle.kts`.
- `user-service`: build file, removed local outbox classes, Flyway `V1.2.0`, `application.properties`, outbox tests.
- `build-logic`: new convention plugin `dpp.cdi-library` (`dpp.kotlin-library` plus Kotlin all-open on `ApplicationScoped`), because the all-open plugin cannot be applied by id from a project build script.
- `.github/workflows/ci.yml`: `dpp-outbox/*` triggers run-all.
- Docs: `design/outbox-reuse-decision.md`, `docs/system-design/*`.
- Not changed at runtime: `notification-preference-service`, `payment-service`, `course-service`, `appointment-service`, `test-service`, `notification-service`, `dpp-commons` (verified by running their suites).

## Architecture Justification

DPP-49 selected an opt-in module over `dpp-commons` placement (CDI ambiguity with `RabbitMqEventPublisher`) and over copy-per-service (six copies of lock and confirm logic). Backoff is computed in SQL so the delay is anchored to failure time without a clock in the JVM. Eligibility is a CDI default bean so the shared relay never imports service domain types. `suppressed_at` is a separate column rather than reusing `published_at` because a suppressed event must not be recorded as broker-published; it adds one nullable column beyond the DDL listed in DPP-49 and the design note is updated to match.

## Risk Assessment

- Kotlin classes and CDI: all-open and bean discovery must work from a library; the `OutboxRepository` subclass in tests proves open members.
- Backoff reorders delivery even with one replica; consumers must tolerate it (DPP-28 gate for preferences).
- Failure-time arithmetic: exponent capped at 20 to avoid bigint overflow.
- JSONB normalizes number text and key order; the test compares semantically with decimals preserved.
- Upgrade path: dropping the pending index must not lose rows; covered by a Flyway upgrade test from V1.1.0.
- Row lock and DB connection are held during connect, publish, confirm and retire; `confirm-timeout` bounds only the confirm wait. Limits are measured with a stalled-socket test and documented, not claimed as 10 s.
- Unroutable messages are confirmed by the broker without a binding; destination bindings must be verified before relay enablement (documented, not changed).

## Execution Checklist

- [x] Fetch DPP-54 from Jira and read the design note, AGENTS.md and system design
- [x] Create this plan
- [x] Add `dpp-outbox` module (settings, build file, beans.xml) and compile
- [x] Move runtime classes, add client name, lossless payload, eligibility, backoff, cleanup
- [x] Switch `user-service` to `:dpp-outbox`, remove local classes, update tests and properties
- [x] Add Flyway `V1.2.0` upgrade migration and fresh-table verification
- [x] Tests: lossless decimals and wire comparison
- [x] Tests: backoff from failure time (slow failure), bounded exponent, later-tick progress past a poison row
- [x] Tests: upgrade from pilot schema (indexes, pending rows, event IDs) and fresh table
- [x] Tests: cleanup (batches, retention, scheduler wiring)
- [x] Tests: eligibility suppression and eligibility failure
- [x] Tests: Kotlin override, CDI resolution, mandatory transaction and rollback
- [x] Tests: client name, stalled broker I/O limits
- [x] Update CI path filter for `dpp-outbox`
- [x] Update design note and system design docs
- [x] Run full verification (infra up, module and six service suites, spotless, build, `git diff --check`)
- [x] Commit (parent review and PR follow)

## Review Follow-up (parent review of 5ff8955)

Accepted findings and planned fixes, recorded before the fixes:

1. High: an eligibility failure was recorded inside the claim transaction, where a PostgreSQL or JPA error leaves it rollback-only (so attempts and backoff roll back and the oldest row is retried every tick), and a plain exception after eligibility writes committed those partial writes. Fix: roll back the claim transaction on any evaluation exception or rollback-only status, then record the failure and backoff in a fresh transaction. `markFailed` is guarded to skip rows already published or suppressed, because releasing the lock lets another relay finish the row.
2. Low: correct the `RabbitMqOutboxSender` KDoc to the measured multi-stage limits and uncertain broker acceptance.
3. Low: `deleteFinishedBefore` selects rows in order with `FOR UPDATE SKIP LOCKED`.
4. Low: cleanup disabled in the `%test` profile; `purge` stops between batches when interrupted; manually created senders in `OutboxRelayBrokerTest` closed in `finally`.
5. Low: this plan's build-logic entry corrected (above).

Deferred by the reviewer: `claimNext` ordering and index optimization.

- [x] Fix 1: relay rolls back evaluation failures and records them in a fresh guarded transaction
- [x] Tests for 1: real PostgreSQL error, swallowed error leaving rollback-only, partial eligibility write rolled back, durable attempts and backoff, class-name-only error, terminal rows not overwritten, poison row does not block newer rows
- [x] Fix 2: sender KDoc
- [x] Fix 3 and its tests: ordered skip-locked cleanup, locked rows skipped, pending rows kept, concurrent purges bounded
- [x] Fix 4: test-profile cleanup off, interruptible purge, sender cleanup in tests
- [x] Focused outbox tests, then spotless, build, module and all-service suites
- [x] Commit

## CI Follow-up: BindException in OutboxBrokerHardeningTest (PR 13, run 47616871820, job 145980331855)

Evidence: on Ubuntu with JDK 25, three `OutboxBrokerHardeningTest` tests failed with `java.net.BindException` from `restartProxy` (stop then start). The earlier `reuseAddress` change did not fix Linux; a local uncached 10-test run on Windows passed. Scope: test resource lifecycle only. Runtime outbox code stays unchanged unless evidence requires it, and I report before expanding scope.

Approach: fetch the full job log and the JUnit artifact (the GitHub MCP in this session has no Actions tools, so use the authenticated `gh` CLI) and keep the exact stacks in the scratchpad; identify what owns the port and why; demonstrate the mechanism with a deterministic test before changing anything; then fix the lifecycle and add regression coverage.

- [x] Fetch and preserve the full CI job log and JUnit XML
- [x] Identify the failing bind and the socket owner from the stacks and the profile/proxy code
- [x] Reproduce the mechanism deterministically (Linux if available locally) before any fix
- [x] Fix the proxy and test setup lifecycle (accept loop, pipes, stop/start, changed port, partial setup cleanup)
- [x] Add deterministic regression tests for the lifecycle
- [x] Verify: focused lifecycle tests, all 10 broker tests with cleanTest --no-build-cache, user-service suite, spotless, build, git diff --check
- [x] Commit (no push)
