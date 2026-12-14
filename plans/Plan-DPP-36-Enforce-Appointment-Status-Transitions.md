# DPP-36 Enforce Valid Appointment Status Transitions

**Brief Description:** Reschedule, cancel and complete must only succeed from `CONFIRMED` or `RESCHEDULED`, checked against the locked current row inside the same transaction as the write. `CANCELLED`, `COMPLETED` and `NO_SHOW` are terminal. Completion is allowed only at or after the current scheduled end. Unknown appointments return 404 at the use-case level; invalid transitions and premature completion return 409. Events are published only for committed valid transitions.

**Implementation Strategy:**

1. TDD seams (from the ticket, agreed in advance): the use-case layer (`AppointmentUseCasesTest`, mock repository), the REST resource layer (`AppointmentResourceTest`, mocked use cases), and the Panache repository integration layer (`PanacheAppointmentRepositoryTest`, real PostgreSQL transactions).
2. Add a shared `requireMutable` guard in `AppointmentUseCases.kt` that throws the existing `AppointmentFinalStateException` (a `ConflictException`, mapped to 409) for terminal statuses.
3. `RescheduleAppointmentUseCase` already loads with `findByAppointmentIdForUpdate`; add the guard right after the load, before availability/overlap checks, save and publish.
4. `CancelAppointmentUseCase`: switch from `findByAppointmentId` to `findByAppointmentIdForUpdate` so cancel serializes with competing transitions, then guard, then `updateStatus` and publish.
5. `CompleteAppointmentUseCase`: load with `findByAppointmentIdForUpdate`, throw `AppointmentNotFoundException` when missing (today an unknown id silently succeeds), guard mutable, reject with a new `PrematureCompletionException` (extends `ConflictException`, 409) when `Instant.now()` is before the locked row's `endAt`, then `updateStatus(COMPLETED)`.
6. The resource keeps its DPP-20 ownership and anti-enumeration behaviour (non-admins get 403 for a missing id, admins 404) and its early `requireMutable` check; the use-case guard under the row lock is the race-safe enforcement.
7. Add a repository integration test proving a second transaction's `findByAppointmentIdForUpdate` blocks until the first commits and then observes the committed terminal status.

**Impacted Services:** `appointment-service` only. Files: `AppointmentUseCases.kt`, `core/exceptions/Exceptions.kt` (new premature-completion conflict), the three test files above. No migration, no API shape change, no new dependency.

**Architecture Justification:** Row lock plus status/end check inside the existing `@Transactional` use cases is the smallest change that makes check and write atomic. A conditional SQL update would also work, but would need a new repository operation and a way to distinguish not-found from final-state on zero rows; the lock reuses the proven `findByAppointmentIdForUpdate` seam already used by reschedule and the reminder claim.

**Risk Assessment:** The main risk is breaking existing tests that mock `findByAppointmentId` for cancel/complete; those mocks move to `findByAppointmentIdForUpdate`. A second risk is time-based completion tests flaking near the boundary; tests use instants safely in the past or future relative to execution. The concurrency test must clean up its fixtures like the existing concurrent-save test. Changing non-admin missing-id responses from 403 to 404 was rejected because it would break the DPP-20 anti-enumeration contract tested in `AppointmentResourceTest`.

**Execution Checklist:**
- [x] Move DPP-36 to In Progress and create worktree `fix/DPP-36-enforce-status-transitions`
- [x] Write this plan
- [x] TDD red: add failing use-case tests (terminal reschedule/cancel/complete, missing complete, premature complete, valid complete from CONFIRMED and RESCHEDULED)
- [x] TDD green: implement guards in the three use cases and the new conflict exception
- [x] Add resource test for NO_SHOW terminal guard and premature-complete propagation
- [x] Add repository lock-serialization integration test
- [x] Add HTTP test for premature/unknown/terminal completion (`AppointmentSecurityHttpTest`)
- [x] Run `:appointment-service:test`, spotless check and `quarkusBuild`
- [x] Prove it works against the local containers and collect evidence (`proof/DPP-36-evidence.log`; authenticated curl blocked by unknown local passwords, same HTTP behaviour proven by the security HTTP test)
- [x] Code reviews by Codex and Claude; fix valid findings and re-review (both final re-reviews: "No findings"; Codex's 404-for-non-admins finding rejected because it conflicts with the DPP-20 anti-enumeration contract, recorded in the PR)
- [x] Push and open PR against `main`
