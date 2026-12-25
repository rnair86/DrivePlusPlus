# DPP-100 evidence

### Run 2026-12-25
- Revision: `7f2b099`. Production code is identical to `97b2fdb`, where the live run was made; the later commit changes one test file.
- Environment: local. Branch jar on http://localhost:8099, previous build container on http://localhost:8080, same PostgreSQL.
- Execution: `python verify.py <env file>`; `.\gradlew.bat :user-service:test :user-service:spotlessCheck`; in `frontend/`: `pnpm typecheck`, `pnpm lint`, `pnpm test`.
- Artifacts: `verify.py`, `verify-output.log`, `test-summary.log`

| Criterion | Scenario | Expected | Observed | Status |
|---|---|---|---|---|
| Baseline | Admin sends both fields to the old build | 200, ignored | 200, ignored | pass |
| AC1 | Admin sends both fields | Saved and returned | 200, saved and returned | pass |
| AC2 | Student changes birth date | 403, nothing changes | 403, unchanged | pass |
| AC2 | Student changes license stage | 403, nothing changes | 403, unchanged | pass |
| AC3 | Student omits both | 200, others saved | 200 | pass |
| AC3 | Student sends nulls | 200, unchanged | 200 | pass |
| Edge | Student resends stored values | 200 | 200 | pass |
| AC4 | Minor birth date, no guardian | 422 | 422 urn:dpp:minor-missing-guardian | pass |
| Edge | Unknown license stage | 400 | 400 | pass |
| Edge | Minor with guardian | 200 | 200 | pass |
| Edge | Another student | 403 | 403 | pass |
| Overlap | Student save during admin stage change, 40 rounds | Admin value kept | 0 lost | pass |
| Overlap | Guardian removed while birth date set to a minor's, 40 rounds | No invalid row | 0 invalid | pass |
| Ticket verification | `:user-service:test :user-service:spotlessCheck --rerun-tasks` on 7f2b099 | All pass | 241 tests, 0 failures, BUILD SUCCESSFUL (test-summary.log) | pass |

Verification: Verified. Passed 14, failed 0, not run 0. Synthetic `dpp100-*@example.com` students remain in the local database.
