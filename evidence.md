# DPP-77 verification

## Verification Context
### Run 2026-12-24T02:20Z (replaces the earlier run; code changed after review)
- Revision: `8bb147f74e601fba3c9e75e851bc693e4d0c804f` (committed unchanged from the verified tree)
- Environment: local. Vite dev server from the worktree on :5176, proxying to the local Compose stack. course-service image rebuilt from main (877d8ad) because the running one predated GET /batches/{id}. Synthetic data only.
- Execution: scripted Playwright run signed in as a local admin; pnpm lint, typecheck, test (244 passed), build. Chrome DevTools snapshot, console, network and Lighthouse ran on the first commit (052e359).
- The course outbox relay is off locally, so the late invoice was created through POST /api/v1/invoices with the awaited enrolmentId while the page was polling.
- Artifacts: `2026-12-23T2150Z/` (Lighthouse report kept local)

## Evidence Table
| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Student with enrolment, invoices, appointment, test | Five sections, course title, batch dates, instructor name, no raw IDs | All shown; 0 ID matches in page text | 2026-12-23T2150Z/record-desktop-light.png | pass |
| AC2 | Unknown ID and malformed ID | Not-found block linking to /students | Shown for both; link opens /students | 2026-12-23T2150Z/not-found-unknown.png, not-found-malformed.png | pass |
| AC3 | Awaited invoice arrives | Banner, refetch every 2s, hidden on match, polling stops | 3 requests in 6s; hidden 1.9s after create; 0 requests in the next 6s | 2026-12-23T2150Z/banner-waiting.png, banner-resolved.png, browser-run.txt | pass |
| AC3 | Invoice never arrives | After 30s: message and Refresh, polling stops | Message about 31s after the banner opened; 0 requests in 6s; Refresh sent 1 | 2026-12-23T2150Z/banner-gave-up.png, browser-run.txt | pass |
| AC4 | Paid invoice | No Record payment | Paid row has no button; pending rows have one. CANCELLED covered by automated test only | 2026-12-23T2150Z/record-desktop-light.png | pass |
| Ticket | Student with nothing | Each section says so | Four empty messages | 2026-12-23T2150Z/record-empty.png | pass |
| Inferred | One section fails | Only that card shows an error; Try again recovers | As expected | 2026-12-23T2150Z/section-error.png, section-recovered.png | pass |
| Design | 390, 768, 1280px; dark | No page overflow; rows stack on phones; no axe violations | As expected; Lighthouse accessibility 100 (desktop, first commit) | 2026-12-23T2150Z/record-390-light.png, record-768-light.png, record-desktop-dark.png, browser-run.txt | pass |

The section-error and section-recovered screenshots also show the waiting banner: they reload the history entry of the previous step, which keeps its route state (awaiting an invoice that never comes).
