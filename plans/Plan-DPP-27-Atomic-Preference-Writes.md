# Plan: DPP-27 atomic preference writes

## Brief Description

Make explicit notification-preference writes safe under concurrency. A single-row insert-or-update and an enabled-only toggle already exist. Bulk edits still lock rows in request order, so two overlapping batches can deadlock. This change locks those rows in a stable key order and proves the ticket's race cases.

## Implementation Strategy

Test-driven, one behavior at a time. Each new behavior starts with a failing test, then the smallest change that makes it pass.

Seams, taken from the ticket:

- `UpsertPreferencesUseCase.execute`: overlapping bulk edits. This catches an order-dependent deadlock and keeps repeated keys in a batch applying in request order. It misses PostgreSQL uniqueness and quiet-hour storage.
- `PanacheNotificationPreferenceRepository` against PostgreSQL (`upsert`, `setEnabled`, `insertIfAbsent`): competing first writes, a toggle that commits after a quiet-hours edit, and seeding racing an explicit write. This catches a uniqueness failure and a toggle that wipes quiet hours. It misses HTTP authorization.

`upsert` and `setEnabled` already use one `INSERT ... ON CONFLICT` statement, and seeding already uses `insertIfAbsent`. Those paths stay. The use case will apply a batch in key order (`eventType`, then `channel`, with original position breaking ties) so equal keys keep their request order, while the returned list stays in request order.

## Impacted Services

- `notification-preference-service` use case `UpsertPreferencesUseCase`
- Tests: `PreferenceUseCasesTest`, `PanacheNotificationPreferenceRepositoryTest`
- No schema change. `insertIfAbsent` stays insert-only.

## Architecture Justification

Row locks are held until the batch transaction commits. Sorting the writes gives every batch the same lock order, which is the standard way to avoid an AB-BA deadlock without a new lock table. A read-then-write toggle would reintroduce the lost quiet-hours update, so the toggle stays a single statement that changes only `enabled`.

## Risk Assessment

- Reordering writes must not reorder two entries for the same key, or revision and event order for that key would change.
- Response order is part of the current API. Return values are mapped back to request order.
- A concurrency test that does not force the two transactions to overlap can pass while the bug remains. The use-case test models exclusive row locks and reports a deadlock. The database test keeps one transaction open until the other is blocked.
- Last-commit-wins is per committed statement. It is not a merge of fields across writers.

## Execution Checklist

- [x] Failing use-case test: two overlapping batches in opposite key order deadlock
- [x] Sort batch writes by key and return results in request order
- [x] That test passes, and a repeated key in one batch still applies in request order
- [x] PostgreSQL: two first writes of a new preference both succeed, one row remains, and the later commit wins
- [x] PostgreSQL: a toggle that commits after a quiet-hours edit keeps those quiet hours
- [x] PostgreSQL: opposite bulk batches both commit
- [x] Existing seed-versus-explicit test still shows both succeed and the explicit row wins
- [x] Sort seeded rows with the same lock order and prove a multi-key explicit batch races seeding without a deadlock
- [x] `:notification-preference-service:test` passes
- [x] Prove the acceptance criteria and record evidence
- [x] Codex review: no findings
- [x] Antigravity re-review: seed lock order and race latches, no remaining findings
- [x] Open the pull request
