# DPP-80 evidence

### Run 2026-12-24T18:30:00Z
- Revision: 6f31739493838a58c650bf14b824653ff964b7e6 (runs made on the identical uncommitted tree)
- Environment: local stack behind Traefik at http://office.localhost:8000; office image rebuilt from main; course-service with COURSE_OUTBOX_RELAY_ENABLED=true; Node 26.8.2, Bun 1.4.5, Chrome
- Execution: pnpm --filter office seed (twice), pnpm e2e, --repeat-each 5, axe negative control, Chrome DevTools and Playwright MCP walkthroughs
- Artifacts: run1/

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Seed run twice | JSON with course, instructor, batch; same IDs | Same IDs both runs | run1/seed-twice.log | pass |
| AC1 (inferred) | Seed with no credentials or a wrong password | Non-zero exit with the reason | Exit 1: missing variables; 422 invalid credentials | run1/seed-failures.log | pass |
| AC2 | pnpm e2e | Register, enrol, invoice, payment, search pass | 2 passed | run1/e2e.log | pass |
| AC2 (inferred) | Runs past a full batch | Seed opens a new batch, course reused | 5 passed; batch 10/10, new batch 2/10 | run1/e2e-batch-rollover.log, run1/batches-after-rollover.txt | pass |
| AC2 (inferred) | Two open batches for the sample course | Spec selects the seeded batch | Failed before the fix (strict mode violation); passed after | run1/before-fix-two-open-batches.log, run1/e2e-after-review.log (Run 2026-12-24T19:00:00Z) | pass |
| AC3 | axe on each screen and dialog, light and dark | No serious or critical violations | None, after waiting for loaded content | run1/e2e-after-review.log (Run 2026-12-24T19:00:00Z) | pass |
| AC3 (inferred) | Low contrast injected in dark mode only | Spec fails | Failed on color-contrast | run1/axe-negative-control.log | pass |
| AC2 | Manual browser walkthrough | Same flow renders, API calls succeed | API calls 200 after sign-in; screenshots | run1/*.png | pass |

Console: 401 on refresh before sign-in (expected), and a CSP "eval blocked" issue that predates this change (app code unchanged).

### Run 2026-12-24T19:00:00Z
- Revision: 51bd63c969a9bfdaee227520743d19bb53c0bc5d
- Execution: pnpm e2e with two open sample batches; lint, typecheck, 314 unit tests, build
- Note: the sample course, instructor and first batch did not exist before the first seed run of this ticket.

### Run 2026-12-24T19:30:00Z
- Revision: 7dcb98ea220850a7b5df8ba3c01c8b7b8cecc7a9 (clean)
- Execution: pnpm e2e (run1/e2e-after-review.log), pnpm seed twice (run1/seed-twice.log), lint, typecheck
- The batch rollover and axe negative control runs are from 6f31739. The seed creation logic and accessibility.ts did not change afterwards.
