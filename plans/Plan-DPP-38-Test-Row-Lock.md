# Plan DPP-38: Serialize test status and result updates with a row lock

* **Brief Description:** Rescheduling, cancellation, and result recording must acquire the same database row lock, evaluate the latest committed test state, verify the instructor assignment against that locked row, and only then save the transition, its event, and its reminder bookkeeping. Today the three use cases already call `lockByTestScheduleId` (introduced by DPP-24), and one integration race (cancel commits first, competing result rejected) is covered in `TestOutboxIntegrationTest`. The remaining gaps are the instructor check, which `TestResource.recordResult` still performs on an unlocked read before the use case runs, and the unproven race directions: result versus result, result commits first versus cancellation, and result versus reschedule including reminder bookkeeping.

* **Implementation Strategy:**

  1. Extend `TestUseCasesTest` first (RED): `RecordTestResultUseCase` rejects a non-admin caller whose raw subject is not the locked row's `examinerOrInstructorId` (including a null examiner and a non-canonical uppercase subject) with `ForbiddenException`, and records/publishes nothing; the assigned instructor and an admin pass.
  2. Change `RecordTestResultUseCase.execute` to take the caller's raw subject (`String?`) and admin flag (`Boolean`) from the REST adapter. Inside the existing transaction it locks the row first, then checks the assignment against the locked row, then applies the existing closed-state rules, then records the result and publishes the event. The resource keeps its existing pre-checks (role gate, missing-test hiding for non-admins, early instructor deny on the unlocked read) so DPP-23 responses are unchanged; the locked-row check is the authoritative re-verification the ticket asks for.
  3. Update `TestResource` to pass subject and admin flag, and update every caller and mock (`TestResourceTest`, `TestOutboxIntegrationTest`, `TestUseCasesTest`) to the new signature.
  4. Add separate-transaction PostgreSQL races in `TestOutboxIntegrationTest`, reusing its holder/competitor latch pattern (`QuarkusTransaction.requiringNew`, `awaitBlockedBy` on `pg_blocking_pids`): (a) two competing results — the waiter is rejected with `TestAlreadyCompletedException`, the first result stays stored, exactly one `test.result.published` event exists; (b) result commits first — competing cancellation is rejected, status stays `COMPLETED`, no `test.cancelled` event; (c) result versus reschedule — competing reschedule is rejected, `scheduled_at` and reminder fields are unchanged, no `test.rescheduled` event; (d) reschedule commits first — the competing result then succeeds against the `RESCHEDULED` row at the new start with reminder fields cleared. Run these before the signature change (except the instructor unit tests, which need it to compile) to confirm whether current locking already serializes them.
  5. Keep `PanacheTestScheduleRepository` and its interface unchanged unless step 4 exposes a stale-read bug; if it does, fix the lock read and add a repository-level separate-transaction test in `PanacheTestScheduleRepositoryTest`.

* **Impacted Services:** `test-service` only. Application layer (`TestUseCases.kt`), REST adapter (`TestResource.kt`), and tests (`TestUseCasesTest.kt`, `TestResourceTest.kt`, `TestOutboxIntegrationTest.kt`, possibly `PanacheTestScheduleRepositoryTest.kt`). No database migration, no API shape change, no other service, no new dependency. Base is `origin/main` at `614e54c`.

* **Architecture Justification:** The pessimistic row lock already in `lockByTestScheduleId` is the right mechanism: competing mutations in separate transactions block on `SELECT ... FOR UPDATE` (via `refresh` with `PESSIMISTIC_WRITE`), then read the winner's committed state under `READ COMMITTED`, so the existing transition rules decide the loser before any save or outbox write. Alternatives rejected: optimistic `@Version` would surface conflicts as transaction failures instead of the existing conflict/not-found responses and would need a migration; serializable isolation is heavier and risks serialization failures on unrelated paths; re-checking state with bulk-update `WHERE status = ...` guards would duplicate transition rules in SQL. Passing the raw subject string and admin flag keeps Quarkus security types in the REST adapter (the DPP-13/DPP-23 convention) while letting the use case verify against the locked row; comparing raw text preserves the existing rejection of uppercase or short-group subjects. The use case throws the framework-free `TestInstructorNotAssignedException` (core exceptions), the shared `TestSchedule.isAssignedTo` predicate is used by both layers, and the adapter converts that exception (and a locked-row not-found for non-admins) to `ForbiddenException`, so no new framework import enters the application layer and DPP-46 direction is preserved.

* **Risk Assessment:**

  * Deadlocks: all three mutations lock the same single test row first and touch no second test row, so lock ordering is consistent; reminder claiming uses `FOR UPDATE SKIP LOCKED` and cannot deadlock with them.
  * Stale persistence-context reads: `updateStatus`/`recordResult` are bulk updates that bypass the persistence context; the locked read refreshes the entity and events use that snapshot, matching current behavior. The new race tests are the check.
  * Ordering change: the instructor check now runs before the closed-state check inside the use case, matching the resource's current order (403 before 409 for a wrong instructor on a closed test). Admin callers are unaffected.
  * Flaky concurrency tests: follow the existing latch plus `pg_blocking_pids` pattern with bounded waits instead of sleeps; each test uses its own student/test ids.
  * Flyway: no migration is added, but tests run against the shared local PostgreSQL, so the service image is rebuilt after test runs per project rules.

* **Execution Checklist:**

  - [x] Fetch DPP-38, move it to In Progress, create worktree `fix/DPP-38-test-row-lock` from `origin/main`
  - [x] Start local PostgreSQL/RabbitMQ and run the baseline `test-service` tests for the touched classes
  - [x] RED: add locked-row instructor unit tests and the four separate-transaction race tests; record failures
  - [x] GREEN: verify instructor assignment against the locked row in `RecordTestResultUseCase`; pass subject/admin from `TestResource`
  - [x] Update all callers/mocks to the new signature; fix any stale-read bug the race tests expose
  - [x] Run `:test-service:test` (68 tests, 0 failures after self-review fixes) and `:test-service:spotlessCheck`; no migration added, so no local image rebuild is required by the Flyway rule
  - [x] Collect prove-it-works evidence for every acceptance criterion
  - [ ] Self-review, then external Codex review until clean
  - [ ] Commit, push, open PR against `main`, link DPP-38
