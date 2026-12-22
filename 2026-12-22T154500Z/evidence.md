# DPP-83 Verification Evidence

### Run 2026-12-22T15:45:00Z
- Revision: tested working tree based on `062c031a4fb676bc781bd30ce788fe45ea05b107` (dirty, pre-commit); committed content-identically as `ead013d7cb6a2f006b6193dd28a9b5c099731c20`. Diff hash `git diff origin/main..HEAD | git hash-object --stdin` before/after commit = `a5b1c89caa6586e5ea4b158dd2cd2397536900d8`.
- Environment: local; shared local PostgreSQL and RabbitMQ; Windows pwsh; Gradle with Java 25; frontend under Bun via pnpm.
- Execution: Gradle `spotlessCheck test quarkusBuild` per service; contract verification script; `pnpm gen:api`, `pnpm lint`, `pnpm typecheck`, `pnpm test`, `pnpm build`.
- Artifacts: `2026-12-22T154500Z/` (relative to proof repository root on the `proof/DPP-83` branch; local copy in `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-83\2026-12-22T154500Z\`)

### Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Regenerated contracts: 22 target query params | None has `required: true` | All 22 pass; failures=0 | `verify-contracts.ps1`, `verify-contracts.log` (Run 2026-12-22T15:45:00Z) | pass |
| AC2 | Regenerated contracts: 4 non-null query params | Each has `required: true` | All 4 pass; failures=0 | `verify-contracts.ps1`, `verify-contracts.log` (Run 2026-12-22T15:45:00Z) | pass |
| AC3 | `userApi.GET('/api/v1/students', {})` typecheck | Typecheck passes | Failed before fix with TS2345 requiring params; passes after regeneration | `reproduction-before.txt`, `typecheck-after.log`, `gen-api-after.log` (Run 2026-12-22T15:45:00Z) | pass |
| AC4 | Admin search with no query params | Page 0, size 20 returned | Integration test `adminSearchesStudentsWithNoQueryParametersUsingDefaultPageAndSize` passes; all 19 StudentResourceTest tests pass | `StudentResourceTest-results.xml`, `gradle-test-summary.log` (Run 2026-12-22T15:45:00Z) | pass |
| Regression | Backend verification | Spotless, tests, quarkusBuild pass for four services | 581 tests, 0 failures, 0 errors; builds succeeded for user, course, appointment, notification services | `gradle-test-summary.log` (Run 2026-12-22T15:45:00Z) | pass |
| Regression | Frontend gates | gen:api, lint, typecheck, test, build pass | gen-api=0, lint=0, typecheck=0, test=0 (89 passed), build=0 | `gen-api-after.log`, `lint-after.log`, `typecheck-after.log`, `vitest-after.log`, `build-after.log` (Run 2026-12-22T15:45:00Z) | pass |

Verification: Verified
Passed: 6 | Failed: 0 | Not run: 0
