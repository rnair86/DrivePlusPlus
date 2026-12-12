# Plan: DPP-22 appointment outbox

## Brief Description

Move appointment booking, rescheduling, cancellation, and reminder events onto the shared transactional outbox. A committed change keeps its outbox row; a rollback keeps neither. A broker outage leaves the original event id to be relayed after recovery. Concurrent reminder jobs queue one reminder, and a reminder for a moved, cancelled, or already-started lesson is suppressed instead of published.

## Implementation Strategy

Test-driven, one behavior at a time. Each cycle writes one failing test, runs it, then adds the smallest production change that makes it pass.

Seams, taken from the ticket:

- `BookAppointmentUseCase`, `RescheduleAppointmentUseCase`, `CancelAppointmentUseCase`, and `FindDueReminderAppointmentsUseCase`. These already publish inside a transaction. A unit test with a fake publisher sees the event shape and misses commit, rollback, and broker confirmation.
- `AppointmentOutboxIntegrationTest` against PostgreSQL and RabbitMQ. This sees the outbox row, a forced rollback, relay after an outage, one reminder under concurrent jobs, and suppression of a stale reminder. It misses downstream notification delivery, which stays with DPP-29.

Follow the payment and course adoption: add `:dpp-outbox`, Flyway `V1.0.2` with the fresh-table DDL, `dpp.outbox.relay.enabled=false`, delete `RabbitMqEventPublisher` and the outgoing SmallRye channel. Reminder claiming uses one `UPDATE ... FOR UPDATE SKIP LOCKED` so the bookkeeping and the outbox row commit together. `AppointmentReminderEligibility` suppresses `appointment.reminder.due` when the locked appointment is missing, not current, or already started. The relay stays off in deployment configuration. `appointment.#` is already bound in the local broker definitions.

## Impacted Services

- `appointment-service` dependency, Flyway, configuration, publisher, reminder repository claim, and eligibility bean.
- `appointment-service` unit tests for the reminder claim and the new integration test.
- No change to `dpp-outbox` or to other services.

## Architecture Justification

`:dpp-outbox` is the adoption contract from DPP-49 and DPP-54. Copying a second outbox runtime would drift from the pilot. The use cases stay the transaction boundary. The eligibility bean is the service-owned check the shared relay already calls, and it sees only the stored row.

## Risk Assessment

- A reminder marked sent before the broker accepts it is the bug this ticket removes. `reminder_sent_at` means queued, not delivered.
- Suppression does not recall an event that was already published.
- The relay stays disabled until the local `appointment.#` binding is the one the test records. Do not enable it in deployment configuration.
- Do not edit `V1.0.0` or `V1.0.1`. The next migration is `V1.0.2`.
- Quarkus tests share the local PostgreSQL. The integration test uses its own schema and exchange.

## Execution Checklist

- [x] Committed booking stores `appointment.created`; a rolled-back booking stores nothing
- [x] Reschedule and cancel commit and roll back with their events
- [x] A reminder's bookkeeping and outbox row commit together and roll back together
- [x] A broker outage keeps the four event ids, and a new relay publishes those ids
- [x] Concurrent reminder runs queue one reminder
- [x] A moved, cancelled, or already-started reminder is suppressed and not published
- [x] The outbox publisher is the only appointment publisher
- [x] Run `:appointment-service:test`
- [x] Codex review: future claims, reset reminder on reschedule, outage-then-move, full-day availability, appointment-scoped event count
- [x] Adversarial review: only the latest reminder for a start is published, and rejected HTTP calls are checked in the outbox
- [x] Open the pull request
