# Plan DPP-31 Enrollment Eligibility

## Brief Description

Jira DPP-31 (`fix`): accept a student enrollment only when the course is active and the batch status is `SCHEDULED`. Reject an inactive course and an `IN_PROGRESS`, `COMPLETED`, or `CANCELLED` batch with a domain conflict. A rejection must not save an enrollment or publish `course.enrollment.created`. Capacity, duplicate, and missing-record checks stay as they are. Student and administrator requests use the same use case.

## Implementation Strategy

Seams, taken from the ticket's listed tests (this run cannot wait for a separate confirmation):

- `EnrollStudentUseCase.execute`: catches inactive-course and non-scheduled-batch rejection, and proves no save and no event. Misses HTTP status mapping and the real row lock.
- `EnrollmentResource.enroll`: catches that a student and an administrator both surface the same conflict from the use case. Misses the rule itself, because the resource delegates.
- `CourseRepository.findByCourseIdForUpdate` and `ClassBatchRepository.findByIdForUpdate`: catch that a locked read returns `active` and `status`. Misses concurrent lock waiting.
- `UpdateCourseUseCase.execute`: locks the course row before save so a deactivation shares that lock with enrollment. The HTTP update does not change `active` today; the use case is the write path that can set it.

Check order inside the existing enrollment transaction, after the batch lock and the course lock, and before capacity, duplicate, save, and publish:

1. Missing batch or course stays a not-found error.
2. Inactive course is `InactiveCourseException` (conflict), even when the batch is scheduled.
3. Any status other than `SCHEDULED` is `BatchNotScheduledException` (conflict), even when the course is active.
4. Capacity and duplicate checks stay after eligibility.

Lock the course with `PESSIMISTIC_WRITE` (`findByCourseIdForUpdate`), matching the batch lock. `UpdateCourseUseCase` takes the same course lock before `save`, including when `active` becomes false. Lock order for enrollment is batch, then course. Course update locks only the course row.

TDD slices, one failing test then the minimum code:

1. Inactive scheduled batch is rejected with no save and no event.
2. In-progress, completed, and cancelled batches on an active course are rejected the same way.
3. Course lock read returns `active`; update locks before save; enrollment reads the course through the lock.
4. Resource test: student and administrator both see those conflicts.

Proof after the suite is green: start local PostgreSQL and RabbitMQ, run `:course-service:test`, then call the enroll endpoint for one success and one rejection and keep the request, response, and log lines.

## Impacted Services

- `course-service` application: `EnrollmentUsecases.kt`, `CourseUsecases.kt`, `Exceptions.kt`.
- `course-service` core: `CourseRepository.kt` (`findByCourseIdForUpdate`).
- `course-service` infrastructure: `PanacheCourseRepository.kt`. `PanacheClassBatchRepository.kt` already locks the batch and maps `status`; no production change unless a test shows the locked read drops status.
- Tests: `EnrollmentUseCasesTest.kt`, `EnrollmentResourceTest.kt`, `PanacheCourseRepositoriesTest.kt`, and the existing `CourseUseCasesTest` update stub once the lock is required.
- No Flyway, API shape, or other service changes. Payment invoicing stays downstream of `course.enrollment.created`, which is published only on success.

## Architecture Justification

Eligibility is a domain rule on the enrollment use case, beside the capacity and duplicate checks, so the REST adapter stays a pass-through for both roles. The course row lock uses the same Panache pessimistic lock as the batch. Putting the check in SQL or in the resource would either hide the rule from unit tests or duplicate it per role. A new deactivation endpoint is out of scope; coordinating the existing course save with the enrollment lock covers the race the ticket names.

## Risk Assessment

- Lock order is batch then course. Course update locks only the course, so it does not cycle with enrollment.
- An inactive course on a non-scheduled batch reports the inactive course. Batch-status tests use an active course.
- Eligibility is checked before capacity and duplicate, so a closed batch is not reported as full.
- Existing enrollments of active scheduled batches must keep working, including outbox integration tests. Courses default to active and new batches default to `SCHEDULED`.
- `UpdateCourseUseCase` on a missing id still inserts, because `findByCourseIdForUpdate` returns null and `save` persists. That matches current `save` behavior.
- A rejected enrollment must not publish, so payment-service does not create an invoice. Proof is the absent event plus no enrollment row, not a payment-service run.
- Quarkus tests share the local database. Run them only after infrastructure is up.

## Execution Checklist

- [x] RED: inactive course is rejected and nothing is saved or published.
- [x] GREEN: `InactiveCourseException` check in `EnrollStudentUseCase`.
- [x] RED: in-progress, completed, and cancelled batches are rejected on an active course.
- [x] GREEN: `BatchNotScheduledException` when status is not `SCHEDULED`.
- [x] RED: locked course read and course update lock, and enrollment uses the locked course read.
- [x] GREEN: `findByCourseIdForUpdate` and `UpdateCourseUseCase` lock.
- [x] Student and administrator resource tests surface both conflicts.
- [x] `:course-service:test` passes with local PostgreSQL and RabbitMQ up.
- [x] Live enroll call: success on an active scheduled batch, and a rejection with no enrollment row and no enrollment event.
- [x] Codex review finding: replace the table-level lock assertion with a two-transaction deactivation test.
- [x] Antigravity review: same lock test, plus flush and clear before the locked batch read.
- [x] Re-review the fixes, then open the pull request.
