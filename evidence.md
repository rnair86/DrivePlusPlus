# DPP-72 evidence

### Run 2026-12-23T17:11:35Z
- Revision: `a8aea9b5a920e70d773e563b649523079c1ec3e4` (clean; every artifact was produced on it)
- Environment: local, Windows 11, JDK 25, Quarkus 3.40.2.1; live run on port 18081 against a new database with generated JWT keys, a placeholder recipient-lookup credential and the outbox broker port set to an unused port
- Execution: `gradlew.bat :user-service:test :user-service:spotlessCheck :user-service:quarkusBuild --rerun-tasks`; `java -jar quarkus-run.jar`; `python live.py`; frontend typecheck, lint, test, build
- Artifacts: live-api.log, live.py, test-summary.txt, gradle-output.log, frontend-checks.log, user-service-startup.log, instructor-list-queries.txt, queries.py, mutations.txt

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | search "priya shah" and by email | only that student, fields populated | as expected | live-api.log | pass |
| AC1 | ordering | last name, first name, id | Anand, Shah Priya, Shah Zara; id tie-break in StudentResourceTest | live-api.log, test-summary.txt | pass |
| AC2 | GET student by id | email, status, phone, dateOfBirth, guardianContact | returned (guardian null for an adult) | live-api.log, StudentResourceTest | pass |
| AC3 | GET instructor by id | email, status, phone, licence, experience, vehicle | returned | live-api.log | pass |
| AC4 | duplicate email | 409 urn:dpp:email-already-registered | matched | live-api.log | pass |
| AC5 | minor without guardian | 422 urn:dpp:minor-missing-guardian | matched | live-api.log | pass |
| To-Do | user-not-found, invalid-credentials codes | those urn codes | 404 and 422 with them | live-api.log | pass |
| Inferred | app starts on a new database | migrations apply, service starts | 5 migrations, started | user-service-startup.log | pass |
| Inferred | office app still builds against the new types | checks pass | all exit 0 | frontend-checks.log | pass |
| Verification | committed contract matches the build | no content difference after quarkusBuild | none (line endings only) | gradle-output.log | pass |
| Implementation plan 2 | no N+1 on instructor list | query count does not grow per row | 3 SELECTs for 3 and for 12 instructors (specialties batched) | instructor-list-queries.txt | pass |
