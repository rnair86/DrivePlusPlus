# Plan DPP-39: Accept only final results when completing a test

* **Brief Description:** The result endpoint accepts `PENDING`, but recording any result completes the test, so a pending submission blocks a later final result. Accept only `PASS` or `FAIL`: reject `PENDING` before any save, status change, or event, in both the REST endpoint and the application use case; keep read compatibility for already-persisted pending results; and provide a read-only preflight SQL report that identifies completed tests still carrying a pending result without modifying them.

* **Implementation Strategy:**

  1. Add `TestPendingResultException` to core exceptions, extending commons `ValidationException` so the existing mapper returns a clear 422 validation response. In `RecordTestResultUseCase.execute`, validate the result first (before locking, saving, or publishing): `PENDING` throws immediately, leaving the row lock uncontended, the test open, and no event written. `PASS`/`FAIL` keep current behavior (lock, examiner constraint, closed-state rules, record, publish).
  2. Enforce the same rule in `TestResource.recordResult` after the existing role, hiding, and assignment pre-checks and before calling the use case, throwing the same core exception; the adapter does not convert it, so the mapper returns 422. Existing DPP-23 responses (403 for wrong/missing-subject instructors, hidden missing tests) are unchanged because the pre-checks run first.
  3. Ship the read-only preflight as a `db/preflight` SQL script (the payment-service precedent), selecting completed tests with pending results ordered by `scheduledAt`. It never writes; rows it reports are left for explicit review. No new endpoint (API redesign is out of scope) and no unused repository finder.
  4. TDD order per the TDD skill: write failing unit tests in `TestUseCasesTest` (PENDING rejected with zero lock/save/publish; PASS and FAIL still complete), `TestResourceTest` (PENDING rejected with zero use-case calls; PASS/FAIL forwarded), a repository test in `PanacheTestScheduleRepositoryTest` (seed completed+PENDING and other rows; the shipped SQL reports only the pending-completed row, read back still `PENDING`, row unchanged), and one separate-transaction integration case in `TestOutboxIntegrationTest` (PENDING attempt leaves status, result, and reminder claim untouched with no result event; a following PASS completes with exactly one result event). Run RED, then implement, then full suite.
  5. Keep `TestResult.PENDING` in the enum and the database check constraint for read compatibility with persisted rows; only the completion path rejects it. Document the accepted values (`PASS`/`FAIL` only) in the service README.

* **Impacted Services:** `test-service` only. Core exceptions (`Exceptions.kt`), application (`TestUseCases.kt`), REST adapter (`TestResource.kt`), repository interface and Panache implementation (`TestScheduleRepository.kt`, `PanacheTestScheduleRepository.kt`), and tests (`TestUseCasesTest.kt`, `TestResourceTest.kt`, `PanacheTestScheduleRepositoryTest.kt`, `TestOutboxIntegrationTest.kt`). No migration, no API shape change beyond the new 422 rejection, no other service, no new dependency. Base is `origin/main` at `ec47c67`.

* **Architecture Justification:** Validation lives at the two boundaries the ticket names — the REST adapter (fast, clear 422 before any work) and the use case (the authoritative rule for every caller, checked before the row lock is taken so a pending submission neither contends for the lock nor touches reminder bookkeeping). A `ValidationException` subtype reuses the existing commons mapper instead of inventing a new error shape. The preflight report is an operator-run SQL script (payment-service `db/preflight` precedent): alternatives (a new admin endpoint, a startup job, an automatic repair) exceed the ticket scope, and automatic repair is explicitly excluded — rows are reported for explicit review. Error precedence at HTTP stays existence/assignment (404 admin, hidden 403 others) before pending validation (422); direct use-case calls validate first.

* **Risk Assessment:**

  * Ordering: HTTP ordering is unchanged for instructors (403 hiding/assignment before 422); for admins a missing test still 404s from the pre-read before the pending check in the resource. Direct use-case callers get 422 for `PENDING` even on a missing test, which is the documented fail-fast validation choice.
  * Reminder eligibility: rejection happens before lock, save, and publish, so `reminderSentAt`/`reminderEventId` and due-reminder claiming are untouched; the integration case asserts this.
  * Existing persisted `PENDING`+`COMPLETED` rows: reads keep working (`PENDING` stays in the enum/constraint); the SQL report only identifies them. Recording a new result on such a row still hits the existing already-completed conflict.
  * Concurrency: validation before the lock cannot race; final results keep the DPP-38 lock ordering unchanged.
  * Flyway: no migration; tests run against the shared local PostgreSQL per project rules.

* **Execution Checklist:**

  - [x] Fetch DPP-39, move it to In Progress, create worktree `fix/DPP-39-final-results` from `origin/main`
  - [x] RED: add failing PENDING-rejection tests (use case, resource, repository preflight, integration)
  - [x] GREEN: add `TestPendingResultException`; validate in use case and resource; add preflight SQL script
  - [x] Run `:test-service:test` (74 tests, 0 failures) and `:test-service:spotlessCheck`
  - [x] Collect prove-it-works evidence for every acceptance criterion
  - [x] Self-review (Low: Stage 1 only)
  - [x] Commit, push, open PR against `main`, link DPP-39 (PR #56; ticket moves to Done after merge)
