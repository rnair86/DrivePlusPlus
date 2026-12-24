# DPP-75 evidence

## Verification context

### Run 2026-12-24T00:10Z (run2)
- Revision: `2e8ada5`, clean. `6c2a7a4` adds tests only; gates rerun on it
- Environment: local. Live: production build on `office.localhost:5177`, `/api` to a throwaway `user-service` container (image `dpp/user-service:latest`, new empty database, own key and admin, outbox relay off), 25 seeded students. Mocked: dev server on `:5175` with browser route handlers
- Execution: Playwright MCP; `pnpm lint`, `typecheck`, `test`, `build`; axe-core; Lighthouse ran once on run1 code
- Artifacts: `run2/`

## Evidence table

| Criterion | Scenario | Expected | Observed | Evidence (run2) | Status |
|---|---|---|---|---|---|
| AC1 | List students (live) | Name link, email, phone, two badges, no UUIDs | As expected | live-list-light.png, live-list-dark.png | pass |
| AC2 | Type "priya" (live) | `/students?q=priya&page=1`; `q=priya&page=0&size=20` | As expected, 200 | live-search.png, api-requests.log | pass |
| AC3 | No students (mocked) | Message and Register link | As expected | mocked-empty-light.png, mocked-empty-dark.png | pass |
| AC4 | 500 then "Try again" (mocked) | Error block; retry requests again and recovers | As expected | mocked-error.png, retry.log, mocked-error-recovered.png | pass |
| AC5 | Gates | lint, typecheck, test, build pass | All exit 0, 201 tests (rerun on `6c2a7a4`) | gates.log | pass |
| Pagination | Page 2 (live) | 1-based URL, 0-based API | As expected | live-page2.png, api-requests.log | pass |
| No match | Search "nobody", then clear (live) | Message; clearing restores the list | As expected | live-nomatch.png, live-after-clear.png | pass |
| Responsive | 390px and 800px (live) | Cards under 768px; table fits at 800px | As expected | live-phone-light.png, live-phone-dark.png, live-tablet.png | pass |
| Loading, past end | Mocked | Skeleton; "No students on this page." | As expected; 300ms timing covered by unit test | mocked-loading.png, mocked-pastend.png | pass |
| Accessibility | axe WCAG 2.2 AA | No violations | None in seven states | accessibility.log | pass |

Verification: Verified. Passed: 10, failed: 0, not run: 0.
