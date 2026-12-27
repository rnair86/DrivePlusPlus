# DPP-109 verification evidence

### Run 2026-12-27T16:40:43Z
- Revision: working tree at `2a3511c281bbe50149163337c6f48484047a63b9` (branch `feat/DPP-109-office-edit-course`; changes committed as `05437471fecd9ae3f2758b92be3cca968cf38d36` with identical content)
- Environment: local Vite dev server `http://localhost:11173` (worktree frontend, `/api` proxied to Traefik `http://localhost:11000`); existing local PostgreSQL/RabbitMQ/course-service containers; admin sign-in through the normal sign-in form; synthetic active and inactive proof courses created by `2026-12-27T164043Z/api-proof.mjs`
- Execution: `api-proof.mjs` via bun; Playwright MCP (1280x1024 desktop, 390x844 mobile, explicit light scheme) and Chrome DevTools MCP (console, network payload, accessibility tree, light/dark emulation); axe-core 4.14.1 via Playwright
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-109\2026-12-27T164043Z\` (`api-proof.mjs`, `api-proof.log`, `proof-data.json`, `browser-proof.log`, `01`–`13` screenshots)

### Run 2026-12-27T16:54:46Z (refresh after review fix)
- Revision: `16b04df3bd164283d42aa6814863e064f87fc19e` (`fix(office): lock course form fields while saving`, on top of `0543747`)
- Environment: same local Vite dev server `http://localhost:11173` and proof courses
- Execution: Playwright MCP pending-save check on the inactive course edit form (PUT route held, then aborted by leaving the page); gates run at the same commit
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-109\2026-12-27T164043Z\14-saving-disabled.png`, `browser-proof.log`

### Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Open `/courses/:id/edit` (desktop and mobile) | Form opens prefilled with the course details | Title, description, type, duration and price prefilled (active and inactive courses); desktop 1280 and mobile 390 with no horizontal overflow | `2026-12-27T164043Z/01-edit-prefilled-desktop.png`, `02-edit-prefilled-mobile.png`, `05-edit-inactive-prefilled.png`, `11-edit-devtools-light.png` | pass |
| AC1 | Fresh read on open | Form shows stored server values, not a stale cached copy | Inactive course prefilled with values written by the API proof; unit tests cover fresh read despite cache and re-read on re-open | `2026-12-27T164043Z/05-edit-inactive-prefilled.png`, `api-proof.log` | pass |
| AC2 | Save a valid change on an active course | Course page shows the change and active state is unchanged | Save navigated to the course page with toast "Course saved."; page shows updated title, Combo, 30 hours, $650.50, new description and Active badge; PUT body has only the five fields (no active); response active=true | `2026-12-27T164043Z/04-course-after-save.png`, `13-chrome-course-after-save.png`, `browser-proof.log` | pass |
| AC2 | Save a valid change on an inactive course | Course page shows the change and stays inactive | Save navigated to the course page with toast; page shows updated title and Inactive badge (Activate course, no New batch); PUT body has no active; response active=false | `2026-12-27T164043Z/05-edit-inactive-prefilled.png`, `06-inactive-after-save.png`, `api-proof.log`, `browser-proof.log` | pass |
| AC3 | Invalid values | Field errors shown and nothing sent | Empty title and price -5 showed "Enter a title." and "The price cannot be negative.", focus on Title, aria-invalid=true, 0 PUT requests, stayed on edit URL | `2026-12-27T164043Z/03-validation-errors.png`, `browser-proof.log` | pass |
| AC4 | Unknown id | "Course not found" | Heading "Course not found" with "Back to courses" link; non-UUID id shows the same; API answers 404 for both | `2026-12-27T164043Z/07-not-found.png`, `api-proof.log` | pass |
| States | Loading | Skeleton rows after 300ms | Held GET shows "Loading course…" with skeleton rows | `2026-12-27T164043Z/08-loading.png`, `browser-proof.log` | pass |
| States | Error with retry | Error alert and Try again; retry reloads the form | 500 read shows "The course was not loaded. Check your connection and try again." + Try again; retry loaded the form prefilled | `2026-12-27T164043Z/09-error.png`, `10-retry-success.png`, `browser-proof.log` | pass |
| Quality | Accessibility (light and dark) | No axe violations; semantic form controls | Axe wcag2a/2aa/21a/21aa/22aa: 0 violations on edit and course pages in light and dark; snapshot shows labelled textbox, combobox, button and link | `2026-12-27T164043Z/browser-proof.log` | pass |
| Quality | Console and network | No console errors/warnings; PUT 200 with five fields | 0 console errors/warnings; PUT 200 body has the five fields only; course page shows Active; dark body rgb(17, 20, 23) | `2026-12-27T164043Z/12-edit-devtools-dark.png`, `13-chrome-course-after-save.png`, `browser-proof.log` | pass |
| States | Saving in flight | Fields and save button disabled with spinner, typed values kept | While PUT was held, Title, Description, Course type, Duration in hours and Price were all disabled; Save changes button disabled with spinner; typed Title value retained | `2026-12-27T164043Z/14-saving-disabled.png`, `browser-proof.log` (Run 2026-12-27T16:54:46Z) | pass |

Verification: Verified
Passed: 11 | Failed: 0 | Not run: 0

Automated checks: at `0543747`, `pnpm lint`, `pnpm typecheck`, `pnpm test` (38 files, 517 tests), `pnpm build` passed; after the review fix at `16b04df` and the test-only stabilisation at `e90f0b0`, all four passed (38 files, 518 tests).

Mockup comparison: the edit screen reuses the New course Stitch layout (`node_c53aad7a06fc4acdb155c083a5d9a35d`): single-column card with Title, Description (optional), Course type, Duration in hours, Price, primary Save changes and secondary Cancel. The course detail page shows the Edit link before the Activate/Deactivate button; the mockup labels it "Edit course" but the ticket asks for an "Edit" link, so the ticket wording is used.
