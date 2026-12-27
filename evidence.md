# DPP-108 verification evidence

### Run 2026-12-27T04:59:48Z
- Revision: working tree at `c4145cd7a1a0eaff8e1d6b3103cd252da446dda5` (branch `feat/DPP-108-office-instructor-detail`; changes committed as `b952cb4111d02094eda2b82c6124edaac9c1c3dc` with identical content)
- Environment: local Vite dev server `http://localhost:11173` (worktree frontend, `/api` proxied to Traefik `http://localhost:11000`); existing local PostgreSQL/RabbitMQ/user-service containers; admin sign-in through the normal sign-in form; synthetic instructors created by `2026-12-27T045948Z/api-proof.mjs`
- Execution: `api-proof.mjs` via bun; Playwright MCP (1280x1024 desktop, 390x844 mobile) and Chrome DevTools MCP (console, network, accessibility tree, colour scheme emulation); axe-core 4.14.1 via Playwright
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-108\2026-12-27T045948Z\` (`api-proof.mjs`, `api-proof.log`, `proof-data.json`, `browser-proof.log`, screenshots). This run's screenshots were superseded by the refresh below after the QA1 spacing fix; the API proof and proof data remain current.

### Run 2026-12-27T05:09:35Z (refresh after review fixes)
- Revision: `fee660160356236c91560ce7dca327eb90cce189` (clean, branch `feat/DPP-108-office-instructor-detail`; fix commit `fix(office): match design spacing on instructor detail`)
- Environment: same local Vite dev server `http://localhost:11173` and Traefik `http://localhost:11000`; same synthetic instructors from `2026-12-27T045948Z/proof-data.json`; light colour scheme set explicitly for screenshots
- Execution: Playwright MCP captures of every screen state (desktop 1280x1024, mobile 390x844), axe-core 4.14.1 in light and dark mode, Chrome DevTools MCP reload, console/network inspection and light/dark emulation screenshots
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\opencode\proof\DPP-108\2026-12-27T050935Z\` (`browser-proof.log`, `01`–`11` screenshots)

### Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Full instructor at `/instructors/:id` (desktop and mobile) | Name, Active badge, email, phone, license number, years of experience, specialties, vehicle show | Hannah Lindqvist, Active, all six fields shown; specialties as chips; no ID rendered | `2026-12-27T050935Z/01-full-desktop.png`, `02-full-mobile.png`, `09-devtools-light.png`, `2026-12-27T045948Z/api-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| AC1 | Account status variants | Active/Suspended/Archived badge text and tone | Live Suspended (sparse instructor) and Archived (worst-case route) rendered with warning/neutral badges | `2026-12-27T050935Z/03-missing-values-desktop.png`, `11-worst-case-mobile.png` (Run 2026-12-27T05:09:35Z) | pass |
| AC1 | Dark mode | Tokens flip with no contrast loss | html[data-mode=dark], body rgb(17, 20, 23); axe 0 violations | `2026-12-27T050935Z/10-devtools-dark.png`, `browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| AC2 | Missing optional values | Phone, license, specialties, vehicle show `-`; zero years stays numeric | Sam Okafor: Phone `-`, License certificate number `-`, Specialties `-`, Vehicle assigned `-`, Years of experience `0 years` | `2026-12-27T050935Z/03-missing-values-desktop.png`, `04-missing-values-mobile.png`, `browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| AC3 | Unknown id | "Instructor not found" with way back | Heading "Instructor not found", link "Back to instructors" -> /instructors; API 404 | `2026-12-27T050935Z/05-not-found.png`, `2026-12-27T045948Z/api-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| AC3 | Non-UUID id | Same not-found state, no crash | API answers 404; unit test `treats an id that is not a UUID as not found` passes; `api-proof.log` | `2026-12-27T045948Z/api-proof.log` (Run 2026-12-27T04:59:48Z) | pass |
| States | Loading | Skeleton rows after 300ms | With GET held, main shows "Loading instructor…" and skeleton rows | `2026-12-27T050935Z/06-loading.png`, `browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| States | Error with retry | Error alert and Try again; retry reloads | GET 500 shows "The instructor was not loaded. Check your connection and try again." + Try again; clearing the failure and clicking Try again loads the record | `2026-12-27T050935Z/07-error.png`, `08-retry-success.png`, `browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| Quality | Accessibility (light and dark) | No serious/critical axe violations; semantic headings and labels | Axe wcag2a/2aa/21a/21aa/22aa: 0 violations both modes; a11y tree has heading level 1 and term/definition pairs | `2026-12-27T050935Z/browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |
| Quality | Worst-case content at 390px and 1280px | No horizontal overflow; long values wrap | Long name/email/vehicle wrap; 7 chips wrap; innerWidth == scrollWidth at 390 and 1280 | `2026-12-27T050935Z/11-worst-case-mobile.png`, `11-worst-case-desktop.png`, `browser-proof.log` (Run 2026-12-27T05:09:35Z) | pass |

Verification: Verified
Passed: 10 | Failed: 0 | Not run: 0

Automated checks at `fee6601`: `pnpm lint`, `pnpm typecheck`, `pnpm test` (37 files, 494 tests), `pnpm build` all passed in `frontend/`.

Mockup comparison (Stitch `node_6dc40e6d99294f77895307543b590e84`): layout matches the in-scope part of the mockup (top bar title "Instructor detail", H1 name with status badge, 3-column details card, neutral specialty chips). Intentional differences: Edit instructor and Suspend buttons and the Batches table are out of scope per the ticket; label reads "License certificate number" to match the existing "License stage" spelling; spacing follows DESIGN.md (12px related fields, 32px sections) and existing components instead of the mockup's one-off theme.

Review notes: SP1 (light screenshot was a duplicate) fixed by recapturing `09-devtools-light.png` in verified light mode; QA1 (spacing) fixed in `fee6601` with refreshed screenshots above.
