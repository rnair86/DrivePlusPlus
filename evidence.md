# DPP-98 evidence

### Run 2026-12-25T05:15:00Z
- Revision: live API run on the build of the tree committed as `05bf3d4`; service tests, Spotless and front-end checks rerun at `5b56b0cd60f57146a0d3a9f747dc9a39f144bd57` (its only later change is one documentation line).
- Environment: the built user-service jar on http://localhost:8099 against the local PostgreSQL; the unchanged service container on http://localhost:8080 for the "before" call.
- Execution: `verify.py` (synthetic instructors with example.com addresses). `:user-service:test :user-service:spotlessCheck` (226 tests executed with `--rerun`, 0 failures). Front-end typecheck, lint, test (340) and build after `pnpm gen:api`.
- Artifacts: `run1/`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | q=ana lo, also padded and upper-case | Ana Lopez returned | Only Ana Lopez, totalElements 1 | run1/live-api.log | pass |
| AC2 | q=% and q=_ | Literal matches only | % returns only "100% DPP98"; _ returns nothing | run1/live-api.log | pass |
| AC3 | q of three spaces | Same as no q | Identical response bodies, 22 instructors | run1/live-api.log | pass |
| AC4 | Instructor token with q; no token | 403; 401 | 403; 401 | run1/live-api.log | pass |
| Ticket plan | Search by an instructor's email | No match | 0 results | run1/live-api.log | pass |
| Verification | Service tests and Spotless | Pass | BUILD SUCCESSFUL | run1/service-test-spotless.log | pass |
| Verification | Front-end checks on the regenerated client | Pass | Pass | run1/frontend-checks.log | pass |
