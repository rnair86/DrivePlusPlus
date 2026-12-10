# Plan DPP-18 Course Roles and Enrollment Ownership

## Brief Description

Enforce role and ownership checks in the course-service REST API (Jira DPP-18, task DPP-026). Course, batch, and session mutations require `ADMIN`. Students can enroll, list, and withdraw only their own enrollments; administrators can act for any student. Instructors keep authenticated course, batch, and session reads but cannot mutate courses or enrollments. Denied calls change no data and publish no events; unauthenticated calls receive 401 (existing `authenticated` policy on `/api/*`).

## Implementation Strategy

Follow the established pattern in `payment-service` `InvoiceResource` (DPP-13) and `notification-service` `TemplateResource`: authorization lives in the REST adapter, core/application use cases stay free of security types, and each method pairs a `@RolesAllowed` annotation (enforced by Quarkus at the JAX-RS boundary) with an explicit check inside the method so plain unit tests can prove rejection with zero use-case calls.

1. `CourseResource`: inject `SecurityIdentity`. `@RolesAllowed("ADMIN")` plus `requireAdmin()` on create and update (checked before the get-then-update sequence). Reads carry no role annotation: DPP-026 preserves catalog read access for authenticated callers, and the existing `authenticated` policy on `/api/*` still rejects anonymous calls with 401 (confirmed by review: annotating reads with the three known roles would narrow that policy for tokens outside those roles).
2. `BatchResource`: same. Admin-only create batch, schedule session, reschedule session, cancel session. Reads (list batches, list sessions) likewise stay authenticated-only.
3. `EnrollmentResource`: inject `SecurityIdentity` and a new `GetEnrollmentUseCase` (application layer, throws `EnrollmentNotFoundException` via the repository) so withdrawal ownership can be checked against the stored record at the REST boundary:
   - `POST /enrollments` and `GET /enrollments?studentId=`: `@RolesAllowed("ADMIN", "STUDENT")` plus `requireSelfOrAdmin(targetStudentId)`.
   - `DELETE /enrollments/{id}`: `@RolesAllowed("ADMIN", "STUDENT")`, load the enrollment, `requireSelfOrAdmin(enrollment.studentId)`, then call the withdraw use case. A missing enrollment returns 404 to an administrator but the same 403 as a foreign enrollment to a student, so the response cannot reveal whether an ID exists.
   - `requireSelfOrAdmin`: `ADMIN` in roles passes for any target. Otherwise the caller must have `STUDENT`, must not have `INSTRUCTOR` (mirrors DPP-13, where an instructor token never passes even if its subject matches), and the raw JWT subject must equal `targetStudentId.toString()` exactly. Comparing the raw string, not `UUID.fromString`, rejects uppercase and short-segment subjects. A non-JWT principal or null subject is rejected with `ForbiddenException`.
4. Tests first: extend `CourseResourceTest`, `BatchResourceTest`, `EnrollmentResourceTest` with an identity helper (default administrator, matching DPP-13) and rejection cases asserting `ForbiddenException` and zero use-case invocations for students, instructors, roleless, mismatched/non-canonical/non-JWT callers. Add `GetEnrollmentUseCase` coverage in `EnrollmentUseCasesTest`. Then add an HTTP `@QuarkusTest` (`CourseSecurityHttpTest` with a copy of payment-service's `JwtTestKeyResource`) proving 401 for missing/malformed/subjectless/tampered tokens, 403 for forbidden roles and cross-student enrollment access, and unchanged course/batch/session/enrollment rows after denied calls, using the local PostgreSQL/RabbitMQ stack.

## Impacted Services

- `course-service` REST API: `CourseResource`, `BatchResource`, `EnrollmentResource`, their three unit tests, new `CourseSecurityHttpTest` and `JwtTestKeyResource` test helper.
- `course-service` infrastructure: `PanacheCourseRepository.save` merges an existing course instead of persisting a duplicate. The HTTP test exposed this pre-existing bug (admin course update returned 500 duplicate key, the same defect DPP-12 fixed for class sessions); without the fix the "administrators can make course changes" criterion cannot pass over HTTP.
- `course-service` application layer: new `GetEnrollmentUseCase` in `EnrollmentUsecases.kt` plus its unit test.
- No database, Flyway, messaging, gateway, or other service changes. Use cases keep their signatures, so emitted events and downstream consumers (payment-service invoicing, notification-service) are unaffected.

## Architecture Justification

Role/ownership checks belong at the web adapter: the enrollment consumer pattern does not exist here (unlike payment-service, every course write enters through REST), and keeping `SecurityIdentity`/`JsonWebToken` out of core/application preserves the clean-architecture rule that those layers are framework-free and unit-testable. Withdrawal ownership needs the stored enrollment, so the resource loads it through a read use case instead of injecting the repository or moving authorization into `WithdrawEnrollmentUseCase`, which would force security context into the application layer. Explicit in-method checks duplicate `@RolesAllowed` deliberately: unit tests call resource methods directly and bypass JAX-RS security, so the checks make denial provable without a container, exactly as DPP-13 and DPP-10 established.

## Risk Assessment

- A student token whose subject is uppercase or short-segment UUID form must be rejected, not parsed into acceptance (same trap fixed in DPP-13 / still present in user-service `StudentResource`).
- An instructor holding both `INSTRUCTOR` and `STUDENT` roles must not pass self-service enrollment checks.
- Withdrawal: loading the enrollment before the ownership check returns 403 for another student's enrollment; a missing enrollment returns 403 to non-admins and 404 to admins, so students cannot probe enrollment existence. Denied students must never reach the withdraw use case, so no status change or `course.enrollment.withdrawn` event occurs.
- Catalog reads intentionally keep the pre-existing authenticated-only policy (no role annotation), per DPP-026's "keep existing read access for authenticated callers"; an HTTP test pins that a roleless-but-authenticated token can still read courses and batches, while anonymous calls get 401.
- Defaulting existing unit tests to an administrator identity keeps current success paths covered without weakening assertions.
- HTTP test cleanup must delete in FK order (enrollments, sessions, batches, courses) and use unique IDs per test to avoid collisions with repository tests sharing the database.

## Execution Checklist

- [x] Add failing authorization cases to `CourseResourceTest`, `BatchResourceTest`, `EnrollmentResourceTest` and confirm they fail for missing authorization. (5 failures, exactly the new cases, before the checks were added.)
- [x] Add `GetEnrollmentUseCase` with unit coverage.
- [x] Enforce admin-only mutations and role reads in `CourseResource` and `BatchResource`.
- [x] Enforce self-or-admin enroll/list and ownership-checked withdraw in `EnrollmentResource`.
- [x] Add `CourseSecurityHttpTest` HTTP coverage for 401, 403, success paths, and unchanged rows. (Also exposed and fixed the pre-existing course-update duplicate-insert bug in `PanacheCourseRepository`.)
- [x] Run `:course-service:test` and record the result. BUILD SUCCESSFUL, full suite green.
- [x] Review with Codex and Claude via delegation, address findings, and record the outcome. Claude: no blocking issues; fixed disposable-exchange test isolation, stored-title assertion after update, and the roleless-read HTTP case. Codex: no write bypass found; fixed the same stray-invoice issue (already isolated, now also asserting zero published events on denied calls via the disposable queue), made missing-enrollment withdrawal return 403 to non-admins, and removed read role allowlists that narrowed DPP-026's authenticated-read policy. Two pre-existing findings left out of scope: `GET /enrollments` without `studentId` likely 500s, and repeating a withdrawal re-publishes `course.enrollment.withdrawn`. Full `:course-service:test` green after fixes.
