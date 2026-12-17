# DPP-45 verification evidence

### Run 2026-12-16T23:39:00Z
- Revision: `1a054b9ac6931a460e375b415c83afd6a86510a0` (product behavior verified at `bcb68f4`; later commits are the design sketch and the Gradle test input)
- Environment: local PostgreSQL on localhost:5432 and RabbitMQ on localhost:5672, already running. `.\gradlew.bat :appointment-service:test --offline` from the DPP-45 worktree.
- Artifacts: [appointment-service-test.log](appointment-service-test.log), [AppointmentOutboxIntegrationTest.xml](AppointmentOutboxIntegrationTest.xml)

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| Core and application have no Quarkus or Jakarta imports, and use-case tests run without a Quarkus runtime | Source scan plus annotation checks in the plain JUnit use-case suites | No framework references in core or application | AppointmentUseCasesTest 36, AvailabilityUseCasesTest 5, ReminderUseCaseTest 3, all failures 0 | appointment-service-test.log | pass |
| Booking, reschedule, cancel, complete, and availability keep their behavior | Existing use-case, resource, and HTTP security tests | Same operations succeed and reject the same invalid cases | AppointmentResourceTest 16, AvailabilityResourceTest 3, AppointmentSecurityHttpTest 13, PanacheAppointmentRepositoryTest 13, all failures 0 | appointment-service-test.log | pass |
| Outbox commit, rollback, and concurrent reminder checks still pass | AppointmentOutboxIntegrationTest | Committed events are stored, rolled-back bookings store none, and overlapping reminder runs queue one event | tests=12, skipped=0, failures=0, errors=0 | AppointmentOutboxIntegrationTest.xml | pass |

Verification: Verified. Passed: 3. Failed: 0. Not run: 0. Suite total: 101 tests, 0 failures.
