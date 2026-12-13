## Brief Description
Investigate and fix the latest CI failure in the appointment concurrency test.

## Implementation Strategy
Inspect the failed run and its test report, trace the failing assertion through the test and appointment implementation, reproduce the cause where possible, and make the smallest evidence-based correction. Run the affected checks and commit the verified changes in an isolated worktree.

## Impacted Services
Appointment service, its HTTP concurrency tests, CI test execution, and this plan. Other components will be assessed if the investigation points to them.

## Architecture Justification
Keep the existing service boundaries and database-backed concurrency guarantees; address the verified failure at its source without introducing infrastructure or unrelated features.

## Risk Assessment
Concurrency failures can depend on timing, resource contention, database state, and transaction boundaries. A test-only change must not conceal a real race; implementation changes must preserve conflict detection and API behavior.

## Execution Checklist
- [x] Identify the failed workflow and test.
- [x] Inspect the system design, failure details, and relevant code; identify the event-count timing race. The failed report does not identify the extra message.
- [x] Implement the smallest appropriate correction.
- [x] Run relevant tests and required Spotless checks; inspect the final diff.
- [x] Commit the verified fix in the isolated worktree.
