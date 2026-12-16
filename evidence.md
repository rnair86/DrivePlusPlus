# DPP-44 evidence

### Run 2026-12-16T22:15:04Z
- Revision: `b8603869e023445a821b848557b54fc15d49df1d` (clean); test and plan changes only since 7ce3a9a, so the live run and mutation results below still apply
- Execution: `.\gradlew.bat :course-service:test :course-service:spotlessCheck :course-service:quarkusBuild --rerun-tasks`
- Artifacts: gradle-test.log, test-summary.txt (95 tests, 0 failures)

### Run 2026-12-16T22:08:47Z
- Revision: `7ce3a9a16dcd59f0df85f36eae734d3fa40cd2fd` (clean)
- Environment: same as below
- Execution: `.\gradlew.bat :course-service:test :course-service:spotlessCheck :course-service:quarkusBuild --rerun-tasks`, then `python live.py`
- Artifacts: gradle-test.log (BUILD SUCCESSFUL), test-summary.txt (92 tests, 0 failures; CourseOutboxIntegrationTest 4/4), results.md, requests.log, course-service.log
- mutation.txt is from the earlier run at db32bf2; adapter sources are unchanged since

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | No framework imports or annotations in core and application | none | none; guard tests pass | CourseUseCasesTest | pass |
| AC1 | Use case unit tests run without Quarkus | pass | 95 tests, 0 failures (unit tests are plain JUnit) | test-summary.txt, gradle-test.log | pass |
| AC2 | Course, batch, enrollment, session REST authorization and behavior | statuses per results.md | all matched | results.md, requests.log | pass |
| AC3 | Business write and outbox row commit and roll back together for all six events | rows unchanged on outbox failure | unchanged | results.md | pass |
| AC3 | Publishing checks through the relay | pass | CourseOutboxIntegrationTest passes | test-summary.txt, gradle-test.log | pass |
| AC3 | Each adapter transaction is covered by a test | removal fails tests (taken at db32bf2; adapters unchanged) | all 8 fail tests | mutation.txt | pass |

Verdict: Verified. Passed 6, failed 0, not run 0.

### Run 2026-12-16T21:58:21Z
- Revision: `db32bf285eaa5f1a85a2fd9254fa8fe6d301a4e1` (clean)
- Environment: local; course-service fast-jar on 127.0.0.1:18081, Java 25, local PostgreSQL in a throwaway schema, throwaway JWT key, outbox relay off
- Execution: `.\gradlew.bat :course-service:test`, `spotlessCheck`, `quarkusBuild -x test`, `python live.py`, per-adapter removal of @Transactional followed by the test task
- Artifacts: mutation.txt (other artifacts were replaced by the later run)
