### Run 2026-12-25T19:20:00Z
- Revision: `f09dda4df5652ca897c9f70c645c2dbef7ff451c` (same source as the screenshots; committed right after capture)
- Environment: local compose stack, Vite dev server from the worktree on :5199 proxying /api to :8000
- Execution: Playwright MCP script in Chromium at 1280x900 and 375x812; Chrome DevTools MCP for console, network and Lighthouse; pnpm lint, typecheck, test, build
- Data: two local test courses (51 batches, no batches)

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Course with batches | Fields, batches with seats left | Title, Active, type, 20 hours, $450.00, description; row with 8 seats left | run1/dpp101-ac1-desktop.png | pass |
| AC2 | No batches | Empty message | "No batches for this course yet." | run1/dpp101-ac2-empty.png | pass |
| AC3 | Unknown id | "Course not found", link to /courses | API 404; heading shown; link opens /courses | run1/dpp101-ac3-unknown.png | pass |
| AC3 | Malformed id | Same | API 404; heading shown | run1/dpp101-ac3-malformed.png | pass |
| AC4 | 51 batches | "Show more batches" loads the rest | 50 rows, then 51; button gone | run1/dpp101-ac4-before.png, run1/dpp101-ac4-after.png | pass |
| Plan | Next page fails, then retry (500 injected by route interception) | Error with retry; rows stay | Message shown; retry gave 51 rows | run1/dpp101-retry-error.png | pass |
| Plan | Batch link | Opens /batches/:id, not-found for now | /batches/{id} shows "Page not found" | Playwright script result | pass |
| Inferred | Phone width 375 | Rows stack, no sideways scroll | Stacked; overflow 0px | run1/dpp101-mobile-375.png | pass |
| Inferred | Accessibility | No violations | Lighthouse accessibility 100, best practices 100 (snapshot) | Run output | pass |

The list-moved message is covered by the existing enrol page tests of the shared component, not in the browser.

Verification: Verified. Passed: 9 | Failed: 0 | Not run: 0

### Run 2026-12-25T19:30:00Z (after review fixes)
- Revision: `fba2f48afab87950b102032ab738e6de3c53aa96` (clean). Changes since run 1: row click, row hover, dash for a blank description; earlier rows' rendering and data paths are unchanged.

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| DESIGN.md table | Click a non-link cell | Opens the batch | URL /batches/{id}, "Page not found" until that screen ships | run2/dpp101-row-hover.png and script result | pass |
| Inferred | Blank description | Dash | Dash shown | course-page.test.tsx | pass |
| Verification | pnpm test, lint, typecheck, build in frontend/office | All pass | 348 tests passed; lint, typecheck, build clean | Run output | pass |
