# Plan: DPP-24 test-service outbox

## Brief Description

Move `test.scheduled`, `test.rescheduled`, `test.cancelled`, `test.result.published`, and `test.reminder.due` onto the shared transactional outbox in one cutover. A committed change keeps its outbox row; a rollback keeps neither. A broker outage leaves the original event ids to be relayed after recovery. Competing mutations on one test emit events only for transitions that were valid against the locked row. Concurrent reminder jobs queue one reminder for the current start, and a reminder for a moved, cancelled, completed, or already-started test is suppressed instead of published.

## Implementation Strategy

Test-driven, one behavior at a time: write one failing test, run it, add the smallest change that makes it pass. Follow the DPP-22 appointment adoption, which solved the same problem.

- Add `:dpp-outbox` to `test-service`. Flyway `V1.0.1` creates `outbox_events` with the fresh-table DDL from `design/outbox-reuse-decision.md` 5.1, and `V1.0.2` adds `test_schedules.reminder_event_id`.
- Delete `RabbitMqEventPublisher` and the `dpp-events-out` channel. Configure `dpp.outbox.*` with `test_user`, and `dpp.outbox.relay.enabled=false` in the deployment configuration. Local compose gets `TEST_OUTBOX_RELAY_ENABLED` (default `false`), like course-service.
- Mutations (reschedule, cancel, record result) read the test with `SELECT ... FOR UPDATE` (`lockByTestScheduleId`, which refreshes the row under the lock), so a competing mutation re-evaluates the committed state and the losing call throws before it writes an outbox row. Existing transition rules stay, including rescheduling a cancelled test.
- Rescheduling to a new start, or reopening a cancelled test, clears `reminder_sent_at` and `reminder_event_id`; an open test rescheduled to the same start keeps them. Starts are truncated to the microsecond PostgreSQL stores.
- `FindDueReminderTestsUseCase` claims due tests with one `UPDATE ... FROM (SELECT ... FOR UPDATE SKIP LOCKED)` (status `SCHEDULED` or `RESCHEDULED`, start after now and within 24 hours, no reminder), records the reminder event id on the row, and publishes to the outbox in the same transaction. `reminder_sent_at` means queued, not delivered.
- `TestReminderEligibility` (an `OutboxEligibility` bean) locks the test row in the relay claim transaction and suppresses `test.reminder.due` when the test is missing, cancelled or completed, moved, already started (checked against database time after the lock is held), or no longer points at this reminder event.

Tests:

- `TestUseCasesTest` (unit): mutations use the locked read; reschedule keeps reminder bookkeeping only for an open test at the same start, and clears it for a new start or a reopened cancelled test; starts are kept to the microsecond.
- `ReminderUseCaseTest` (unit): the claim, the recorded event id, and the published envelope share one id.
- `TestOutboxIntegrationTest` (PostgreSQL + RabbitMQ, own schema and exchange): commit and forced rollback for all five producers; competing cancel vs. result emits one event; concurrent reminder runs queue one; moved, cancelled, completed, and started reminders are suppressed; outage -> reschedule -> recovery suppresses the stale reminder; outage keeps the five ids and a new relay publishes them with the original id, routing key, persistent delivery, and payload; the outbox publisher is the only `DomainEventPublisher`.
- `TestSecurityHttpTest`: rejected calls are checked against the outbox, since the relay is now what publishes.

Proof for `prove-it-works`: the `:test-service:test` run log, plus a live run of the service image with the relay enabled against local PostgreSQL and RabbitMQ, showing the REST calls producing outbox rows that reach a `test.#` queue.

## Impacted Services

- `test-service`: build dependency, Flyway `V1.0.1` and `V1.0.2`, `application.properties`, use cases, repository port and Panache adapter, JPA entity and mapper, new `TestReminderEligibility`, deleted `RabbitMqEventPublisher`.
- `test-service` tests: unit tests, the HTTP disposable resource, the security HTTP test, and the new outbox integration test with its infrastructure and broker proxy.
- No change to `dpp-outbox`, `dpp-commons`, other services, or the local broker definitions (`test.#` is already bound).

## Architecture Justification

`:dpp-outbox` is the adoption contract from DPP-49 and DPP-54; a second runtime would drift. The use cases stay the transaction boundary, as section 5.2 requires until DPP-46 moves the wiring into adapters. The eligibility bean is the service-owned check the shared relay already calls, and it sees only the stored row. A row lock on the mutation read is the smallest change that makes "events only for valid transitions" true under concurrency; optimistic versioning would need a new column and retry handling for the same result.

## Risk Assessment

- Overlap with DPP-37 (reminder for the current start) and DPP-38 (row lock): this ticket's acceptance criteria require the reminder reset, current-start claim, and the mutation lock, so they land here, as DPP-22 did for appointments. DPP-38's instructor-assignment check and DPP-39's final-result rule are not touched.
- Suppression does not recall an event that was already published; downstream revalidation stays with DPP-37/DPP-29.
- The relay stays disabled in deployment configuration until the rollout gates pass.
- Do not edit `V1.0.0`. Quarkus tests share the local PostgreSQL; outbox tests use their own schema and exchange. Rebuild the service image after the migrations, as AGENTS.md requires.

## Execution Checklist

- [x] Add `:dpp-outbox`, Flyway `V1.0.1`/`V1.0.2`, outbox configuration; delete `RabbitMqEventPublisher`
- [x] Committed schedule stores `test.scheduled`; a rolled-back schedule stores nothing
- [x] Reschedule, cancel, and record result commit and roll back with their events
- [x] Competing cancel and result on one test emit one event
- [x] Reschedule keeps reminder bookkeeping only for an open test at the same start
- [x] Reminder bookkeeping and outbox row commit and roll back together
- [x] Concurrent reminder runs queue one reminder; past tests are not queued
- [x] Moved, cancelled, completed, or started reminders are suppressed
- [x] Outage -> reschedule -> recovery suppresses the stale reminder and relays the reschedule
- [x] Broker outage keeps the five event ids; a new relay publishes them with the original contract
- [x] Outbox publisher is the only test-service publisher
- [x] Security HTTP test checks the outbox
- [x] Run `:test-service:test`, spotless, build; rebuild the service image
- [x] Prove it works (evidence table)
- [x] Codex adversarial review and Antigravity review; fix valid findings; re-reviews clear
- [ ] Open the pull request
