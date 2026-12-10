# DPP-18 evidence

PR: https://github.com/rnair86/DrivePlusPlus/pull/30 (merged, merge commit 9796c0c)

Proof method: HTTP integration tests (`CourseSecurityHttpTest`) against the running Quarkus
application with PostgreSQL and the RabbitMQ connector via a disposable exchange; unit tests
assert zero use-case invocations on denial. No secrets are present in the logs on this branch.

| Acceptance criterion | Proof | Result |
| --- | --- | --- |
| Students can enroll, list, and withdraw their own enrollments; targeting another student is denied | `EnrollmentResourceTest`; HTTP `enrollmentOwnershipIsEnforcedOverHttp`, own-enroll/list/withdraw in `authorizedCallersCanReadAndManage` | pass |
| Administrators can manage enrollments for any student and make course, batch, and session changes | Unit tests with admin identity; HTTP admin flows asserting stored title/status changes | pass |
| Instructors retain authenticated reads and cannot change enrollments or perform course mutations | HTTP `forbiddenMutationsReturn403AndLeaveDataUnchanged`; instructor reads 200 in `authorizedCallersCanReadAndManage` | pass |
| Denied calls do not change data or publish events; unauthenticated calls receive 401 | Zero-use-case unit assertions; HTTP unchanged-row assertions and published-event count deltas; anonymous/malformed/subjectless/tampered token tests | pass |

Before/after: `red-phase-excerpt.log` (5 failing authorization tests before the fix);
`green-course-service-test.log` (full `:course-service:test` on the merged code, exit 0).
