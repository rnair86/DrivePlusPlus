## Verification Context

### Run 2026-12-23T19:37:00Z
- Revision: `12a883b` (clean)
- Environment: local, isolated course-service jar on port 18081, fresh PostgreSQL schema, Java 25, throwaway JWT key pair
- Execution: `gradlew :course-service:quarkusBuild -x test`, `java -jar quarkus-run.jar`, `python verify.py <base-url> <private-key>`
- Artifacts: `run1/http.log`, `run1/startup.log`, `verify.py`

### Run 2026-12-23T19:50:00Z
- Revision: `3244b3c` (clean). Differs from `12a883b` only in a unit test and two docs; no runtime code changed, so the live run above still applies.
- Execution: `gradlew :course-service:test` (95 tests, 0 failures), `gradlew :course-service:spotlessCheck` (pass), `gradlew :course-service:quarkusBuild -x test` (pass)
- Also at `12a883b`: `pnpm lint`, `typecheck`, `test` (168 passed) and `build` in frontend/office pass

### Run 2026-12-23T20:15:00Z (current)
- Revision: `59c7bad` (clean), includes the BatchSeats rename and added tests
- Execution: `gradlew :course-service:test` (95 tests, 0 failures), `spotlessCheck` (pass), `quarkusBuild -x test` (pass), live rerun of `verify.py` (15/15)
- Artifacts: `run2/http.log`, `run2/startup.log`
- All rows below were re-observed in this run

## Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Capacity 10, 3 active, 1 withdrawn, list and get | seatsLeft 7 | 7 on both | run2/http.log | pass |
| AC1 | Create a batch of 10 | seatsLeft 10 | 10 | run2/http.log | pass |
| AC2 | Get unknown batch | 404 urn:dpp:batch-not-found | same | run2/http.log | pass |
| AC3 | Student enrols and withdraws with own ID | 403 both, no seat taken | 403 both, enrolment still ACTIVE | run2/http.log | pass |
| AC3 | Instructor enrol and withdraw | 403 | 403 | run2/http.log | pass |
| AC4 | Admin enrols into full batch | 409 urn:dpp:batch-full | same, seatsLeft 0 | run2/http.log | pass |
| AC4 | Admin enrols duplicate | 409 urn:dpp:already-enrolled | same | run2/http.log | pass |
| Inferred | Anonymous get batch; student reads own enrolments | 401; 200 | 401; 200 | run2/http.log | pass |

Verification: Verified. Passed: 8 rows (15 checks) | Failed: 0 | Not run: 0
