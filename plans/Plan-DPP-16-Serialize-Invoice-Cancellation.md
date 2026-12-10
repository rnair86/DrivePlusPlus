# Plan: DPP-16 Serialize invoice cancellation with payment recording

## Brief Description

`CancelInvoiceUseCase` reads the invoice without a lock and then updates its status. `RecordPaymentUseCase` locks the invoice row with `SELECT ... FOR UPDATE`. A cancellation that reads PENDING before a payment commits later overwrites the status with CANCELLED, so a paid invoice ends up cancelled while its payment stays recorded. Cancellation also ignores payments: a partially paid PENDING invoice can be cancelled today.

Goal: cancellation takes the same row lock as payment recording, evaluates eligibility after the lock, and rejects any invoice that has a payment record with a billing conflict (HTTP 409).

## Implementation Strategy

1. `core/exceptions/Exceptions.kt`: add `InvoiceHasPaymentsException(id) : ConflictException`.
2. `core/repository/PaymentRepository.kt`: add `existsForInvoice(invoiceId): Boolean`. `PanachePaymentRepository` implements it with `count("invoiceId", ...) > 0`.
3. `application/usecase/InvoiceUseCases.kt`: `CancelInvoiceUseCase` takes `InvoiceRepository` and `PaymentRepository`, loads with `findByIdForUpdate`, keeps the PAID and CANCELLED checks, throws `InvoiceHasPaymentsException` when a payment exists, otherwise sets CANCELLED.
4. Under READ COMMITTED, `FOR UPDATE` waits for the competing transaction and returns the committed row. The payment-existence query runs after the lock, so it sees a payment that committed first.

Tests:
- `InvoiceUseCasesTest` (unit): pending and overdue invoices without payments are cancelled; a pending invoice with payments is rejected without an update; paid and cancelled checks use the locked read; missing invoice throws not-found.
- `InvoiceResourceTest` (HTTP integration): a partially paid invoice returns 409 and keeps its status and payment; an unpaid invoice returns 204; a missing invoice returns 404. Update the existing admin flow, which currently cancels a partially paid invoice.
- `PanachePaymentRepositoriesTest` (PostgreSQL integration, both orderings): one transaction holds the lock and stays open until a second backend is seen waiting on it through `pg_blocking_pids`, then commits.
  - Payment first: cancellation fails with a conflict, the status stays PENDING, and one payment remains.
  - Cancellation first: payment fails with `InvoiceCancelledException`, the status stays CANCELLED, and no payment exists.

Proof (step 5): the failing payment-first test output before the fix, the passing suite after, and a live HTTP run against the local stack.

## Impacted Services

- `payment-service` only: the cancel use case, the payment repository port and its Panache adapter, the exceptions, and the tests. The HTTP response for a partially paid cancellation changes from 204 to 409. There is no schema change and no event change.

## Architecture Justification

- Reusing `findByIdForUpdate` gives both workflows one lock order (the invoice row first), which serializes them without deadlock risk and without a new mechanism.
- A pessimistic row lock matches the existing payment path. An optimistic version column would need a migration and retry handling for no added benefit.
- A payment-existence check, rather than `sumPaidForInvoice > 0`, matches the rule "reject when any payment record exists".

## Risk Assessment

- Behavior change: clients that cancelled partially paid invoices now get 409. The ticket requires this.
- Lock waits: cancellation now blocks while a payment holds the row. Both transactions are short.
- `markOverdue` updates status without this lock. Its `WHERE status = 'PENDING'` is re-checked after a row lock wait, so it cannot overwrite CANCELLED or PAID. That path is out of scope.
- The concurrency tests use real threads and must not flake: they wait on `pg_blocking_pids` instead of sleeping, and use timeouts.

## Execution Checklist

- [x] Write the PostgreSQL ordering tests and confirm the payment-first case fails on the current code
- [x] Add `InvoiceHasPaymentsException` and `PaymentRepository.existsForInvoice`
- [x] Lock and check payments in `CancelInvoiceUseCase`
- [x] Update unit tests in `InvoiceUseCasesTest`
- [x] Update HTTP tests in `InvoiceResourceTest`
- [x] Run `.\gradlew.bat :payment-service:test` and lint
- [x] Collect proof in `proof/DPP-16`
- [x] Reviews by Codex and Antigravity; fix findings (all findings were in the concurrency test helper; two rejected with reasons in the PR)
- [x] Open the PR
