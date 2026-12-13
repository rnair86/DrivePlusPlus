# Plan DPP-32: Scope session reschedule and cancellation to the parent batch

## Brief Description

DPP-32 (Bug, 2 points): the nested routes `PUT` and `DELETE /api/v1/batches/{id}/sessions/{sessionId}` pass only the session ID to the use cases, so a request naming the wrong batch can still reschedule or cancel a session that belongs to another batch. Treat batch ID and session ID as a single lookup. A mismatched pair must return the same 404 (`SessionNotFoundException`) as an unknown session, leave the session unchanged, and publish no event or outbox entry. Matching pairs keep succeeding with unchanged routes and responses.

## Implementation Strategy

TDD, vertical slices at the two seams named in the ticket (pre-agreed seams):

1. **Slice A (red) — signatures first, behavior unchanged.** Add `batchId: BatchId` as the first parameter of `RescheduleSessionUseCase.execute` and `CancelSessionUseCase.execute` (batch-first, mirroring `ScheduleSessionUseCase`). Pass `BatchId(id)` from `BatchResource.reschedule`/`cancel`. Use cases still resolve via `findBySessionId(sessionId)` in this slice. Update every existing caller/test to the new signature and add mismatch tests:
   - `SessionUseCasesTest`: reschedule and cancel with a session owned by another batch throw `SessionNotFoundException`, with `verify(exactly = 0)` on `save` and `publish`.
   - `BatchResourceTest`: verify both use cases receive `BatchId(batchId)` alongside the session ID.
   Run both test classes and record the mismatch failures as the before-proof.
2. **Slice B (green) — scoped lookup.** Add `findByBatchIdAndSessionId(batchId, sessionId)` to `ClassSessionRepository`, implemented in `PanacheClassSessionRepository` as one Panache query (`batchId = ?1 and id = ?2`, `singleResultOptional`). Both use cases resolve the session with this scoped lookup before any mutation and reuse the existing `SessionNotFoundException(sessionId)` on no match, so mismatched and unknown pairs are indistinguishable (same 404). Remove `findBySessionId` (its only callers were these two use cases) and re-stub mocks in `SessionUseCasesTest` from `findBySessionId` to `findByBatchIdAndSessionId`.
3. Update the remaining signature callers: `SessionChangeRepositoryTest` (manual use-case calls) and `CourseOutboxIntegrationTest` (8 injected use-case calls; batch ID is in scope at every site).
4. Run `./gradlew.bat :course-service:test` with the local PostgreSQL/RabbitMQ compose stack up, plus Spotless check. Then prove-it-works with a live service call (see checklist).
5. Reviews: Codex and Claude CLIs (user-requested) on `git diff origin/main...HEAD` plus acceptance criteria only; fix valid findings, re-run affected proof, re-review the delta.
6. Push `fix/DPP-32-scope-session-batch` and open a PR against `main` titled `fix(DPP-32): <summary>` with the work-issue PR body sections and the evidence table.

Files changed:

- `course-service/.../core/repository/ClassSessionRepository.kt` — replace `findBySessionId` with `findByBatchIdAndSessionId`.
- `course-service/.../infrastructure/repository/PanacheClassSessionRepository.kt` — scoped Panache query.
- `course-service/.../application/usecase/SessionUseCases.kt` — batch-first signatures; scoped resolution in reschedule/cancel; payload and audience logic unchanged (batch still loaded from `existing.batchId`, which the scoped lookup guarantees equals the requested batch).
- `course-service/.../web/api/BatchResource.kt` — pass `BatchId(id)` into both use cases.
- Tests: `SessionUseCasesTest.kt`, `BatchResourceTest.kt`, `SessionChangeRepositoryTest.kt`, `CourseOutboxIntegrationTest.kt`.

## Impacted Services

- `course-service` only. No API route, DTO, event payload, or response changes. No new Flyway migration. No new dependency.
- Test-only callers in `SessionChangeRepositoryTest` and `CourseOutboxIntegrationTest` updated for the signature change; behavior under test unchanged.

## Architecture Justification

- **Single scoped repository lookup** (chosen): matches the ticket wording ("Treat the batch and session IDs as a single lookup"), is race-free, and keeps the scope rule in the persistence seam where `listByBatch` already lives.
- **Use-case comparison after `findBySessionId`** (rejected): also correct, but two-step and leaves an unscoped finder as the tempting default for future mutations; the ticket lists `PanacheClassSessionRepository.kt` as a target file.
- **Resource-level check only** (rejected): the use cases are also called directly in tests/integration paths; the guarantee belongs in the use case so every caller is scoped.
- Removing `findBySessionId` instead of keeping it: after Slice B it has no callers; dead code in the core port invites the exact unscoped-mutation bug this ticket fixes.

## Risk Assessment

- Signature change touches 4 test files — compile errors will surface any missed caller; full `:course-service:test` is the guard.
- Scoped query property names (`batchId`, `id`) must match `ClassSessionJpaEntity`/`BaseJpaEntity`; `SessionChangeRepositoryTest` (real Panache) covers this.
- Mismatch must not leak existence: always throw `SessionNotFoundException(sessionId)` with the session ID only, never revealing the owning batch. Existing exception message already does this.
- `BatchNotFoundException` path (session exists, batch row gone) is unchanged and still covered by `doesNotPublishWhenTheBatchForASessionIsGone`.
- DPP-33 (session date/time/state validation) is related but out of scope; no overlap in these files beyond signatures.

## Execution Checklist

- [x] Transition DPP-32 to In Progress; create worktree `fix/DPP-32-scope-session-batch` from `origin/main`; copy `.env` files
- [x] Read target files, exceptions, entity, and all callers of the two use cases
- [x] Slice A red: batch-first signatures + resource wiring; add mismatch tests (use case + resource verify); run tests, save failing output (`proof/DPP-32/red-slice-a.log`: exactly the 2 mismatch tests failed)
- [x] Slice B green: `findByBatchIdAndSessionId` in port + Panache impl; switch use cases; remove `findBySessionId`; re-stub mocks
- [x] Update `SessionChangeRepositoryTest` and `CourseOutboxIntegrationTest` call sites
- [x] Run `./gradlew.bat :course-service:test` (infra stack up) and Spotless check; all green (`proof/DPP-32/full-after-spotless.log`)
- [x] Prove-it-works: built jar run on port 18081 with ephemeral JWT keypair; HTTP driver exercised matching/mismatched/unknown reschedule and cancel (`proof/DPP-32/live-http.log`, all checks passed); Postgres shows exactly 3 outbox events for the session and the stored row rescheduled+CANCELLED (`proof/DPP-32/db-outbox.log`); evidence table in the PR
- [x] Codex review on diff + acceptance criteria; Claude review likewise; fix valid findings; re-run affected proof; re-review delta (Claude: HTTP coverage minor, then unknown-session nit, then total-outbox minor — all fixed, final re-review clean. Codex: field/total-outbox minor — fixed, final re-review clean)
- [x] Commit (code + tests + this plan), push, open PR against `main` with evidence table and review notes; link PR on DPP-32 (PR #48)
