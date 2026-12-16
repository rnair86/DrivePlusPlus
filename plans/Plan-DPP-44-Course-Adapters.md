# Plan DPP-44: Move course-service framework wiring into adapters

* **Brief Description:** The `course-service` use cases import `jakarta.enterprise.context.ApplicationScoped` and `jakarta.transaction.Transactional`. Make them plain Kotlin and move CDI wiring and transaction boundaries into `infrastructure.adapter`, following DPP-40 to DPP-43. Behavior, HTTP and event contracts, enrollment locking, batch-scoped session mutations and atomic outbox writes stay as they are. Prerequisite DPP-19 (course outbox) is Done. 3 story points, base `origin/main` at `ba20c6a`.

* **Acceptance Criteria:**
  1. `core/` and `application/` import no Quarkus or Jakarta framework classes. Unit tests run without a Quarkus runtime.
  2. Course, batch, enrollment and session REST operations keep their authorization and domain behavior.
  3. The DPP-19 commit, rollback and publishing checks for all six events still pass.

* **Implementation Strategy:** One vertical slice per use case file, each tested and committed on its own.
  1. Remove `@ApplicationScoped` and `@Transactional`; keep constructors and `execute` signatures.
  2. Declare a port interface in the same file for each transactional operation: `CreateCourse`, `UpdateCourse`, `CreateClassBatch`, `EnrollStudent`, `WithdrawEnrollment`, `ScheduleSession`, `RescheduleSession`, `CancelSession`.
  3. Add one `@ApplicationScoped` adapter per port that builds the plain use case and overrides `execute` with `@Transactional`.
  4. Add `@Produces` methods for the six non-transactional use cases: `GetCourse`, `ListCourses`, `ListBatches`, `GetEnrollment`, `ListEnrollmentsForStudent`, `ListSessionsForBatch`.
  5. Rewire `CourseResource`, `BatchResource`, `EnrollmentResource` and the tests to the ports.
  6. Add framework guard tests (annotations and imports) and update the system design note.

* **Impacted Services:** `course-service` only: four use case files, new `infrastructure/adapter/` package, three REST resources, tests, and one paragraph of `docs/system-design/driving-school-system-design.md`. No migration, dependency, HTTP or event change.

* **Architecture Justification:** Same pattern as the four merged adapter tickets. Ports make callers go through the CDI proxy that applies the transaction. Rejected: transactions in REST resources (scatters boundaries), one large adapter (couples unrelated operations).

* **Risk Assessment:**
  * A missing `@Transactional` on an adapter would split the business write from the outbox write, or release `FOR UPDATE` locks early. The HTTP security tests, the enrollment versus course deactivation race and the cancel versus reschedule race must run against the adapters. Sequential capacity is covered by a unit test on the plain use case and, through the adapter, by the live HTTP 409 check. No test races two enrollments for the last seat.
  * A concrete use case left in a test `@Inject` field would fail CDI resolution.
  * Plain classes must carry no scope or `@Inject` annotation, or beans become ambiguous.
  * The running course-service container keeps the old image until rebuilt; there is no migration, so Flyway is unaffected.

* **Execution Checklist:**
  - [x] Move Jira DPP-44 to In Progress
  - [x] Create worktree `.worktrees/refactor-DPP-44-course-adapters`
  - [x] Run baseline `:course-service:test` (90 tests, 0 failures)
  - [x] Write this plan
  - [x] Slice 1: course use cases
  - [x] Slice 2: batch use cases
  - [x] Slice 3: enrollment use cases
  - [x] Slice 4: session use cases
  - [x] Guard tests and system design note
  - [x] Full `:course-service:test` and `spotlessCheck`
  - [x] Prove it works (live run of the built service in a throwaway schema)
  - [x] Self-review (review-diff, High): Approve at 7ce3a9a
  - [x] External review (Codex, gpt-6.2-sol medium): Request changes at d511d51, fixed, Approve at b860386
  - [x] Publish evidence and open PR: https://github.com/rnair86/DrivePlusPlus/pull/61
  - [ ] Merge (user), then Jira Done, retrospective comment, remove worktree only with approval
