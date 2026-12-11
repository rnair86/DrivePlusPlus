# DPP-20 evidence

Branch: fix/DPP-20-appointment-roles (commits 4d5ae52, ac418a0, 5cc2c7b)
Contract: Jira DPP-20 acceptance criteria. Plan: plans/Plan-DPP-20-Appointment-Roles-Ownership.md.

Commands (PowerShell, local PostgreSQL/RabbitMQ stack up):

- Red: `.\gradlew.bat :appointment-service:test --tests "*AppointmentResourceTest" --tests "*AvailabilityResourceTest" --tests "*AppointmentUseCasesTest"` against resources with only the identity constructor added -> 6 new authorization tests failed, existing tests passed (`red-unit.log`).
- Green: `.\gradlew.bat :appointment-service:test` -> BUILD SUCCESSFUL (`green-appointment-service-test.log`, `green-unit.log`, `green-http.log`).

Proof method: unit tests asserting zero use-case invocations on denial, plus `AppointmentSecurityHttpTest`
exercising the running application over HTTP on a disposable schema/exchange, inspecting stored rows and
the disposable queue's published-event count.

| Acceptance criterion | Proof | Result |
| --- | --- | --- |
| Students view/book/reschedule/cancel own appointments; cannot act for another student or complete any | AppointmentResourceTest matrices; HTTP forbiddenCallsReturn403AndLeaveDataUnchanged + authorized self book/reschedule/cancel flow | pass |
| Instructors view and complete assigned lessons; cannot complete another instructor's lesson | Unit complete matrix; HTTP instructor complete 204, other-instructor 403, student complete 403 | pass |
| Instructors change own availability only; availability reads open to signed-in callers | AvailabilityResourceTest own/rejected matrix; HTTP define own 201, other 403, reads 200 incl. roleless token | pass |
| Administrators manage appointments and availability across accounts | Default-admin unit paths; HTTP admin book-for-student, complete, define, unscoped list | pass |
| Denied requests leave state unchanged and create no event; unauthenticated 401 | Zero-use-case unit assertions; HTTP unchanged rows + publishedEvents delta; anonymous/malformed/subjectless/tampered token tests | pass |
| Final-state appointments cannot be mutated back (review addition) | Unit finalStateAppointmentsCannotBeMutatedAgain; HTTP completed-reschedule 409 | pass |
