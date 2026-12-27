# DPP-110 verification evidence

### Run 2026-12-27T18:20:37Z
- Revision: working tree at base `0eb3bd368c6e684dd5fd4cc231ea2e768accbe0a` on branch `feat/DPP-110-office-add-session` (changes committed as `d9be9f539b03d6d91ad707cd97dcb20db18a9904` with identical content; follow-up `779fe2f3d6eb8488821cbe28a1298ee4b4734cec` changes only fractional-second time comparison in the model and its tests, unreachable from the time input, so these browser artifacts remain current)
- Environment: local Vite dev server `http://localhost:11173` (worktree frontend, `/api` proxied to Traefik `http://localhost:11000`); existing local PostgreSQL/RabbitMQ/course-service containers; admin sign-in through the normal sign-in form using a local secret helper (no credentials logged); synthetic proof course, instructor and batch created by `api-proof.mjs`
- Execution: `api-proof.mjs` via bun; Playwright MCP (1280x1024 desktop, 390x844 mobile, explicit light scheme); Chrome DevTools MCP (accessibility snapshot, form fill/click, network request body/response, console, light/dark emulation); axe-core 4.14.1 via Playwright (`axe-proof.mjs`)
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-110\2026-12-27T182037Z\` (`api-proof.mjs`, `api-proof.log`, `proof-data.json`, `axe-proof.mjs`, `axe.log`, `browser-proof.log`, `vite-dev.log`, `01`-`12` screenshots)

### Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Valid session at the first batch date | 201, toast, dialog closes, session appears in date order | POST 201, toast "Session added.", dialog closed, 12 Jan row first, refreshed list sorted | `2026-12-27T182037Z/05-added-start-boundary.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC1 | Valid session at the last batch date with blank location | 201, session appears in date order last, blank location sent as null and shown as `-` | POST 201 location null, 20 Feb row last with `-`, dialog closed | `2026-12-27T182037Z/06-added-end-boundary.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC1, AC4 | Add a middle session in Chrome DevTools at 2027-01-18 09:30-11:00 | 201, row sorted between 12 Jan and 20 Jan, GET refetched | POST 201 body `{sessionDate:"2027-01-18",startTime:"09:30",endTime:"11:00",location:"Training Yard B"}`; response status PLANNED; 5 rows in order 12 Jan, 18 Jan, 20 Jan, 25 Jan, 20 Feb; GET 200 | `2026-12-27T182037Z/11-chrome-added-middle.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC2 | Date outside the batch | Field error, `aria-invalid`, nothing sent | 2027-01-11 showed "Date must be within the batch dates.", Date invalid, dialog open, 0 POSTs | `2026-12-27T182037Z/03-date-outside-batch.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC2 | End time not after start time | Field error, `aria-invalid`, nothing sent | 11:00-11:00 showed "End time must be after the start time.", End time invalid, dialog open, 0 POSTs | `2026-12-27T182037Z/04-interval-error.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC2 | Missing required values | Field errors, focus on first error, nothing sent | Three inline errors shown, Date focused and invalid, 0 POSTs | `2026-12-27T182037Z/02-validation-required.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC3 | Server refuses with 422 session-outside-batch | Dialog stays open with values, action sentence, no server detail | Alert "Date must be within the batch dates.", values kept, detail not shown, dialog open | `2026-12-27T182037Z/07-server-refusal.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC3 | Server refuses with 422 invalid-session-interval | Dialog stays open, action sentence for interval | Alert "End time must be after the start time."; Cancel closed and focus returned | `2026-12-27T182037Z/browser-proof.log`, `2026-12-27T182037Z/api-proof.log` | pass |
| AC3 | Server 500 / network failure | Dialog stays open with values and failure sentence | Delayed 500 showed "The session was not added. Check your connection and try again."; values kept; fields re-enabled | `2026-12-27T182037Z/08-saving-disabled.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| AC4 | Both batch boundary dates accepted | First and last batch dates pass validation and save | 2027-01-12 and 2027-02-20 both POST 201 and appear in the sessions table | `2026-12-27T182037Z/05-added-start-boundary.png`, `2026-12-27T182037Z/06-added-end-boundary.png`, `2026-12-27T182037Z/proof-data.json` | pass |
| States | While sending | Submit disabled with spinner, fields disabled, values kept | Submit disabled with spinner, inputs disabled/greyed, typed values retained | `2026-12-27T182037Z/08-saving-disabled.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| Interaction | Cancel and Escape | Close without sending; focus returns to trigger | Cancel and Escape closed dialog, 0 POSTs, focus returned to Add session button | `2026-12-27T182037Z/browser-proof.log`, `2026-12-27T182037Z/10-batch-page-mobile.png` | pass |
| Quality | Mobile layout at 390x844 | Dialog fits, no horizontal overflow | Dialog 342x382 inside 390x844; scrollWidth 390 == innerWidth 390 | `2026-12-27T182037Z/09-dialog-mobile.png`, `2026-12-27T182037Z/10-batch-page-mobile.png` | pass |
| Quality | Dark mode | Dark tokens applied to dialog | data-mode dark; body rgb(17,20,23), dialog rgb(38,44,52), text rgb(230,233,237) | `2026-12-27T182037Z/12-chrome-dialog-dark.png`, `2026-12-27T182037Z/browser-proof.log` | pass |
| Quality | Accessibility | No axe violations; labelled fields and dialog | 0 violations across 6 light/dark, desktop/mobile, page/dialog/error scans | `2026-12-27T182037Z/axe.log`, `2026-12-27T182037Z/browser-proof.log` | pass |
| Quality | Console and network | No console errors/warnings; expected POST/GET | Chrome console 0 errors, 0 warnings (Vite debug and React DevTools info only); POST 201 then GET sessions 200 | `2026-12-27T182037Z/browser-proof.log` | pass |
| Quality | Mockup and design review | Matches Stitch Add session layout; deviations documented | Header Add session button, centered dialog, field order and actions match; shared dialog shell/tokens and unshown states follow DESIGN.md | `2026-12-27T182037Z/01-dialog-open-desktop.png`, `2026-12-27T182037Z/12-chrome-dialog-dark.png`, `2026-12-27T182037Z/browser-proof.log` | pass |

Verification: Verified
Passed: 17 | Failed: 0 | Not run: 0

Automated checks: at `d9be9f5`, `pnpm lint`, `pnpm typecheck`, `pnpm test` (39 files, 555 tests), `pnpm build` passed; at fix commit `779fe2f`, all four passed (39 files, 558 tests). `api-proof.log`: 9 API checks passed. `axe.log`: all 6 scans passed.
