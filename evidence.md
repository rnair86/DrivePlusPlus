# DPP-97 evidence

### Run 2026-12-25T04:35:00Z
- Revision: `6073baffcceb1f9482976474f3d9b8e2f31c8fc1` (clean)
- Environment: local docker compose stack behind the gateway; office served by the Vite dev server from the issue worktree on http://localhost:5197, signed in as a local admin.
- Execution: Playwright MCP drove the live screen. Error and empty states used responses intercepted in the browser. Chrome DevTools MCP ran a Lighthouse snapshot audit against mocked API responses (accessibility 100, best practices 100, no console messages; `lighthouse-desktop.html`). `pnpm typecheck`, `lint`, `test`, `build` in `frontend/`.
- Data: local course database holds 26 active and 2 inactive courses.
- Artifacts: `2026-12-25T0435Z/`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Active and inactive courses (live API) | Both listed with their state | 28 courses over 2 pages; Active and Inactive badges shown | 2026-12-25T0435Z/dpp97-page1-full.png, 2026-12-25T0435Z/dpp97-page2.png | pass |
| AC2 | Failed load (500 injected in browser), then retry | Error with retry | Message and "Try again"; retry reloaded from the live API | 2026-12-25T0435Z/dpp97-error.png, 2026-12-25T0435Z/dpp97-retry-before.png, 2026-12-25T0435Z/dpp97-retry-after.png | pass |
| AC3a | No courses (empty response injected in browser) | Empty message | "No courses yet." | 2026-12-25T0435Z/dpp97-empty.png | pass |
| AC3b | Page past the end (live API, page=9) | Link back to first page | "No courses on this page." with link; link opens ?page=1 | 2026-12-25T0435Z/dpp97-past-end.png, 2026-12-25T0435Z/dpp97-past-end-after.png | pass |
| Ticket plan | Title link before the detail ticket ships | Existing not-found page | Not-found page at /courses/{id} | 2026-12-25T0435Z/dpp97-detail-not-found.png | pass |
| Inferred (DESIGN.md) | 390px and 900px widths | Stacked cards; icon rail; no horizontal scroll | As expected | 2026-12-25T0435Z/dpp97-mobile.png, 2026-12-25T0435Z/dpp97-tablet.png | pass |
| Inferred (DESIGN.md) | Dark colour scheme | Readable table and badges | As expected | 2026-12-25T0435Z/dpp97-dark.png | pass |
| Verification section | Front-end checks | All pass | typecheck, lint, 340 tests, build pass at 71b5e30 | 2026-12-25T0435Z/checks.log | pass |

Revision `71b5e3064c5280c3b695b0783fcf907a0126a009` adds tests only, so the UI observations made at `6073baf` still apply. `checks.log` was rerun at `71b5e30`.
