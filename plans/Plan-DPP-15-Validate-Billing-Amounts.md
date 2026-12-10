# Plan: DPP-15 validate billing amounts

## Brief Description

Payment recording and invoice creation accept zero, negative, fractional-cent, and out-of-range amounts, and a zero-price enrollment creates a pending invoice that can receive reminders. Require positive amounts in exact cents, skip invoices for free enrollments, and keep historical nonpositive billing rows from generating reminders.

## Implementation Strategy

`invoices.amount` and `payments.amount` are already `NUMERIC(10,2)`, so PostgreSQL rounds extra fractional digits and accepts zero and negative values. The supported positive range is `0.01` through `99999999.99`.

Add `MonetaryAmount` in payment-service core. `requirePositiveCents` uses `setScale(2, RoundingMode.UNNECESSARY)`, rejects a scale that is not exact, rejects nonpositive values, and rejects amounts outside `NUMERIC(10,2)`. Trailing zeros such as `10.100` normalize to scale 2. `enrollmentPrice` uses the same exact-cent and range checks, returns null for exact zero (including `0.000`), and rejects negative and fractional prices.

Call `requirePositiveCents` in `CreateInvoiceUseCase` and `RecordPaymentUseCase` before a balance calculation, status change, or save, and store the normalized value. `GenerateInvoiceOnEnrollmentUseCase` returns without an insert or `payment.invoice.created` event when the price is exact zero, and throws `InvalidMonetaryAmountException` (a `ValidationException`, HTTP 422) for any other invalid price. `CreateInvoiceRequest` and `RecordPaymentRequest` expose the same check, and `InvoiceResource` uses it before the use case.

`PanacheInvoiceRepository.save`, `insertIfAbsent`, and `PanachePaymentRepository.save` normalize again so a direct repository write cannot bypass the rule. `findDueReminders` requires `amount > 0`, so a legacy zero invoice is not reminded.

`V1.0.8` adds a before-insert and before-update-of-amount trigger. A new nonpositive amount is rejected. An update that leaves a historical nonpositive amount unchanged is allowed, so status and reminder updates keep working and no billing row is deleted or rewritten. A read-only preflight, `db/preflight/nonpositive-billing-amounts.sql`, lists existing nonpositive invoices and payments. The repository runs that statement. The migration does not block startup and does not modify those rows, because a validated `CHECK (amount > 0)` would reject later status updates on the preserved rows.

## Impacted Services

- `payment-service` application use cases, invoice and payment repositories, invoice API DTOs, Flyway `V1.0.8`, and the nonpositive-amount preflight.
- PostgreSQL `invoices` and `payments` triggers only. No other service, API contract, or column type changes.

## Architecture Justification

The exact-cent rule has to run before PostgreSQL sees the value, because `NUMERIC(10,2)` rounds instead of rejecting fractional cents. One core function keeps the HTTP, enrollment, and repository paths on the same rule. The database trigger is the backstop for SQL that skips the application. A `NOT VALID` check was rejected because PostgreSQL still applies it to every update of a violating row, which would break overdue and reminder updates on preserved history. The preflight stays read-only, matching the DPP-14 duplicate report, so rollout does not rewrite billing history.

## Risk Assessment

- A Hibernate update that sets `amount` on a legacy nonpositive row is rejected when the new amount is still nonpositive only if it differs from the stored amount. An unchanged amount is allowed.
- Jackson may drop trailing zeros in a JSON number. Tests will send a scale that survives parsing, including a string decimal if the number token collapses.
- The trigger function references `OLD` only on update. An insert must not read `OLD`.
- Applying `V1.0.8` on the shared local database requires rebuilding the payment-service image in the same session so Flyway checksums stay aligned.
- Zero-price handling must not treat fractional or negative prices as free.

## Execution Checklist

- [x] Reproduce with a failing use-case test: zero, negative, fractional-cent, and out-of-range invoice and payment amounts are stored today.
- [x] Add `MonetaryAmount` and `InvalidMonetaryAmountException`.
- [x] Validate and normalize create-invoice and record-payment before any write or balance change. Accept exact trailing zeros.
- [x] Skip exact-zero enrollments with no invoice and no event. Surface other invalid prices. Keep positive enrollments on the DPP-14 insert-if-absent path.
- [x] Reject nonpositive repository writes and exclude nonpositive invoices from due reminders.
- [x] Add the read-only preflight and `V1.0.8` trigger that preserves historical amounts.
- [x] Cover the acceptance criteria in `InvoiceUseCasesTest`, `InvoiceResourceTest`, and `PanachePaymentRepositoriesTest`.
- [x] Run `.\gradlew.bat :payment-service:test` and record the result. Build succeeded. `public` is at Flyway `1.0.8`.
- [x] Prove the API and the database behavior outside the unit tests. Live payment-service returned 422 for invalid amounts, stored `150.100` as `150.10`, completed the balance at `150.10`, and left a repeated zero-price enrollment with no invoice. A fractional course price raised `InvalidMonetaryAmountException` and was nacked.
- [ ] Review with Codex and Antigravity, then fix valid findings. Codex findings are addressed in the follow-up commit: message text is decoded as a decimal, extreme exponents are rejected before rescaling, V1.0.9 reports preserved nonpositive and NaN amounts before it rejects new NaN values, and overdue notices skip those historical rows. Antigravity's review is still running.
