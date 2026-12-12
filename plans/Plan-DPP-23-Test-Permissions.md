# Plan: DPP-23 test permissions

## Brief Description

Signed-in callers can schedule, read, and record any driving test. Restrict scheduling to administrators, student reads to the caller's own id, and result recording to administrators or the assigned examiner.

## Implementation Strategy

Test-driven, one behavior at a time. Each cycle writes a failing test, runs it, then adds the smallest check that makes it pass.

Seams, taken from the ticket:

- `TestResource`: role and ownership. This catches a forbidden call before a use case runs. It misses lifecycle rules and the container's 401 for a caller with no token. `/api/*` is already `authenticated`, so that 401 is existing behavior.
- `GetTestScheduleUseCase`, added only when result recording must read the current examiner before the record use case runs. It returns the stored schedule or throws not found. It does not know roles.

Administrators schedule, reschedule, cancel, list any student, and record any result. Students list only their own id and cannot change a test or record a result. Instructors record a result only when the JWT subject equals `examinerOrInstructorId`. An unassigned test, a mismatched subject, or a non-admin looking up a missing test is forbidden and does not call the record use case.

## Impacted Services

- `test-service` REST resource and its unit tests.
- A get-by-id use case and its unit test, only for the result check.

## Architecture Justification

The resource is the seam that already sees the JWT. The use cases stay free of roles, matching the other services. Loading the schedule before `RecordTestResultUseCase` keeps the permission decision out of result validation.

## Risk Assessment

- A subject that is not the canonical UUID string must be denied, including uppercase.
- A missing test must not be distinguishable to a non-admin.
- Existing resource tests assume an administrator. Their helper default must stay an administrator so those tests keep passing.

## Execution Checklist

- [x] Student cannot schedule, reschedule, or cancel
- [x] Student lists only their own tests
- [x] Instructor records only an assigned test; admin records any; others are denied before the record use case
- [x] Run `test-service` tests
- [x] HTTP tests: unauthenticated 401, authenticated 403, unchanged rows, no new events
- [x] Container `@RolesAllowed` rejects disallowed roles before parameter binding
- [x] Codex and Antigravity review, then open the pull request
