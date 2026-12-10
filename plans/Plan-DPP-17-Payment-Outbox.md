# Plan: DPP-17 Move payment events to the transactional outbox

## Brief Description

Payment-service already depends on `:dpp-outbox`, owns the section 5.1 `outbox_events` table (V1.0.3), and injects `DomainEventPublisher`, which resolves to `OutboxEventPublisher`. Invoice creation and payment recording therefore already insert the outbox row in the same transaction as the write.

Two gaps remain. The reminder and overdue jobs read eligible invoices and update them afterwards, so two overlapping runs can each publish an event for the same invoice. The deployment config still declares `mp.messaging.outgoing.dpp-events-out`, the direct publisher channel the adoption contract says to remove.

## Implementation Strategy

- Replace the reminder read-then-update with one `UPDATE ... FROM (SELECT ... FOR UPDATE SKIP LOCKED) RETURNING` that sets `reminder_sent_at`. Publish `payment.reminder.due` only for the returned rows, in that same transaction.
- Replace `markOverdue` the same way: the update sets `OVERDUE` and returns only the rows it changed. Publish `payment.overdue` only for those rows.
- Flush before the native update and clear the persistence context after it, so a managed `PENDING` entity cannot be flushed back over the claim.
- Remove `mp.messaging.outgoing.dpp-events-out.*`. Keep the incoming enrollment channel. Leave `dpp.outbox.relay.enabled=false` until the target environment's durable `payment.#` binding and its consumer are verified. A broker confirm does not prove a queue received the event. Tests call `drain()` themselves.
- Point `EnrollmentCreatedBrokerTest` at the AMQP client. It was using the outgoing channel only to inject `course.enrollment.created`.

Tests:
- `InvoiceUseCasesTest`: the scheduled use cases publish one event per claimed row and do not mark rows themselves.
- `EnrollmentCreatedListenerTest`: a replayed enrollment that inserts nothing publishes nothing.
- `PaymentOutboxIntegrationTest` (messaging package, disposable schema and exchange):
  - Each of the four event types has an outbox row after commit and none after rollback.
  - A failing send leaves the row pending with its original event id; the next send publishes that id. The row is what survives a restart.
  - Two concurrent reminder runs and two concurrent overdue runs produce one event each.
  - One relayed message of each of the four event types keeps its routing key, persistent delivery, event id, two-decimal amount, and ISO date. The broker payload matches the stored JSON.
  - `OutboxEventPublisher` is the only `DomainEventPublisher`.
  - Replaying an enrollment creates one invoice and one `payment.invoice.created` row.

## Impacted Services

`payment-service` only: invoice repository claim, the two scheduled use cases, outgoing channel config, and tests. No new migration. No change to event names or payload fields.

## Architecture Justification

The shared relay, table, and publisher already match `design/outbox-reuse-decision.md`. Duplicating them in payment-service would fork DPP-54. `FOR UPDATE SKIP LOCKED` is the same claim the relay uses, so overlapping jobs skip a row another job holds and the loser inserts nothing. `reminder_sent_at` means the reminder was queued, not that a consumer confirmed it; `published_at` stays the relay's broker confirmation.

## Risk Assessment

- A crash after the broker confirms and before `published_at` is set sends the event again with the same id. That is the documented at-least-once behavior.
- A reminder or overdue row queued before the invoice is paid is still sent after recovery. The relay does not re-check invoice status. That suppression is not a DPP-17 gate. The schedule checks belong to the later reminder tickets. `reminder_sent_at` means the row was queued, not that a consumer confirmed it.
- `clear()` drops other managed entities in the transaction. The scheduled use cases load nothing else before the claim.
- Removing the outgoing channel breaks any test that injected it. The enrollment broker test is the one caller and will publish with the AMQP client.
- Enabling the relay delivers pending local rows on the next start. That is the intended recovery.

## Execution Checklist

- [x] Atomic reminder and overdue claims, and use cases that publish only claimed rows
- [x] Remove the outgoing channel and leave the relay disabled until the target binding is verified
- [x] Publish enrollment fixtures with the AMQP client
- [x] Unit and integration tests for the acceptance criteria
- [x] `.\gradlew.bat :payment-service:test` and spotless (86 tests, 0 failures). Later commits re-ran the outbox integration class.
- [x] Codex review and an adversarial Claude review. Both cleared the warm-up commit. The last commit only keeps the outage failure visible if the proxy cannot restart.
- [x] Open the PR
