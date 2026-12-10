# Plan DPP-14 One Invoice Per Enrollment

## Brief Description

Stop payment-service from billing an enrollment more than once. A repeated or concurrent enrollment event keeps the existing invoice, including a cancelled one, and does not publish another invoice-created event. A manual create of a second invoice for the same enrollment is a billing conflict. Invoices with no enrollment ID stay allowed.

## Implementation Strategy

Add a read-only SQL preflight that lists duplicate enrollment IDs with each invoice and its payments. `PanacheInvoiceRepository` runs that same statement. A new Flyway migration locks `invoices`, refuses to continue when any non-null enrollment ID is duplicated, and otherwise adds a partial unique index. It does not update or delete billing rows.

`insertIfAbsent` inserts with `ON CONFLICT DO NOTHING`. `CreateInvoiceUseCase` uses it for a non-null enrollment ID and throws `DuplicateEnrollmentInvoiceException` when the row already exists, before publishing. `GenerateInvoiceOnEnrollmentUseCase` uses the same insert and publishes `payment.invoice.created` only when the insert created the row. A null enrollment ID still uses a normal insert.

## Impacted Services

- `payment-service` invoice creation, enrollment consumer, invoice repository, and Flyway
- No other service changes. Course-service outbox work stays blocked until this rollout is in place.

## Architecture Justification

The unique index is the race boundary. A check-then-insert in application code still lets two transactions create two invoices. `ON CONFLICT DO NOTHING` makes the enrollment consumer's create-if-absent one statement, and a conflict does not mark the transaction rollback-only. The manual API and the consumer differ only in whether an existing row is a conflict or a successful no-op. The preflight stays outside Flyway so an operator can read duplicates before startup runs the migration.

## Risk Assessment

- A cancelled invoice still owns its enrollment ID, so a replay must not create a replacement.
- Several invoices with a null enrollment ID must remain valid.
- The migration must fail closed when duplicates exist and must leave those rows and their payments in place.
- The publisher still sends during the transaction. A rollback after a successful insert can emit an event for a row that does not commit. That durability gap stays in DPP-17.
- Local payment data from DPP-13 used null enrollment IDs, so the new migration should apply on the shared database.

## Execution Checklist

- [x] Add the preflight query and failing repository, use-case, and listener tests.
- [x] Confirm the enrollment path still creates a second invoice before the fix.
- [x] Add the unique index migration, `insertIfAbsent`, and the conflict versus no-op behavior.
- [x] Run `:payment-service:test` against local PostgreSQL and RabbitMQ.
- [x] Record a retired duplicate's enrollment link before clearing it, and publish the invoice event only after commit.
