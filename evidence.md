# DPP-99 evidence

### Run 2026-12-25T15:34Z
- Revision: `d972538` (clean; rerun after review fixes, replaces earlier runs)
- Environment: local. Branch jar on http://localhost:8099, previous build container on http://localhost:8080, same PostgreSQL.
- Execution: `python verify.py <env file>`; `.\gradlew.bat :user-service:test :user-service:spotlessCheck`; in `frontend/`: `pnpm typecheck`, `pnpm lint`, `pnpm test`.
- Artifacts: `verify.py`, `verify-output.log`
- Checks: user-service 234 tests, 0 failures (226 before the change); spotlessCheck pass; office typecheck and lint pass, 340 tests pass.

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| Baseline | Admin sends both fields to the old build | 200, ignored | 200, still CERT-OLD / 3 | verify-output.log | pass |
| AC1 | Admin sends both fields | Saved and returned | 200, CERT-NEW / 4 | verify-output.log | pass |
| AC2 | Instructor changes license | 403, unchanged | 403, unchanged | verify-output.log | pass |
| AC2 | Instructor changes years | 403, unchanged | 403, unchanged | verify-output.log | pass |
| AC2 | Instructor blanks license | 403, unchanged | 403, unchanged | verify-output.log | pass |
| AC3 | Instructor omits both | 200, unchanged | 200, unchanged | verify-output.log | pass |
| AC3 | Instructor sends nulls | 200, unchanged | 200, unchanged | verify-output.log | pass |
| Edge | Instructor resends stored values | 200 | 200 | verify-output.log | pass |
| AC4 | yearsExperience = -1 | 422, unchanged | 422, unchanged | verify-output.log | pass |
| Edge | yearsExperience = 0 | 200, saved | 200, 0 | verify-output.log | pass |
| Edge | Admin registers with yearsExperience = -1 | 422 | 422 | verify-output.log | pass |
| Edge | Stale save after an admin correction (repository level, InstructorResourceTest) | Admin value kept | Kept | gradle test | pass |
| Out of scope note | Empty string clears license (admin) | 200, empty | 200, empty | verify-output.log | pass |

Verification: Verified. Passed 13, failed 0, not run 0. Every PUT scenario also checks firstName: saved on 200, unchanged otherwise.

Test data left in the local database: synthetic instructor e1d998b1-5d4b-4a4b-b45a-d9490397e5dd, 23ac9254-4a72-4b66-87c4-bc62cd48306b and 49d43917-4918-4a87-9cd1-452e14dd9592, b06b7054-5567-45e9-8b9d-0e40a5e9a65f.
