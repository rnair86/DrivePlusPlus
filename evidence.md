# Proof Evidence: DPP-106

## Verification Context

### Run 2026-12-26T15:18:54Z
- Revision: `d18e3dd432241d1c95867d9d8fcb4077f450ea3e` (clean)
- Environment: local (`vite preview --host 127.0.0.1 --port 11179`, Playwright headless Chrome, mocked `/api/v1/*` routes, Node 26.8.2, Bun + pnpm 12.21.0)
- Execution:
  - `pnpm lint && pnpm typecheck && pnpm test && pnpm build` (35 test files, 471 tests passed; eslint + prettier clean; tsc clean; vite build clean)
  - `node C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/verify-dpp-106.mjs` (6 Playwright scenarios + axe-core WCAG check + network trace + console/page error assertions)
- Artifacts:
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/verify-dpp-106.log`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/01-course-active-desktop.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/02-new-batch-desktop.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/03-new-batch-mobile.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/04-course-after-create.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/05-course-inactive.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/06-validation-end-before-start.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/07a-page1-no-active-show-more.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/07b-page2-active-instructor.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/08-no-active-instructors.png`
  - `C:/Users/rohit/.gemini/antigravity-cli/brain/60aaa7c8-9c2c-4a34-be7f-eb12ff1e4d0d/scratch/proof/DPP-106/2026-12-26T151854Z/09-error-inactive-course.png`

## Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Active course and instructor submit valid batch | Batch created (201), navigates to `/courses/:id`, batch appears with all seats left (15/15), toast shown; 0 axe violations on desktop and mobile | Navigates to `/courses/:id`, shows David Miller with 15 capacity and 15 seats left and "Batch created." toast; 0 axe violations | 2026-12-26T151854Z/01-course-active-desktop.png, 2026-12-26T151854Z/02-new-batch-desktop.png, 2026-12-26T151854Z/03-new-batch-mobile.png, 2026-12-26T151854Z/04-course-after-create.png (Run 2026-12-26T15:18:54Z) | pass |
| R6 | Inactive course detail page | "New batch" link is hidden for inactive courses | "New batch" link count is 0 on inactive course page | 2026-12-26T151854Z/05-course-inactive.png (Run 2026-12-26T15:18:54Z) | pass |
| AC2 | End date before start date | Field error shown on end date and nothing is sent | "End date must be on or after the start date." shown inline; `POST /api/v1/batches count = 0` recorded in `verify-dpp-106.log` | 2026-12-26T151854Z/06-validation-end-before-start.png, 2026-12-26T151854Z/verify-dpp-106.log (Run 2026-12-26T15:18:54Z) | pass |
| AC3 | Only active instructor is on page 2 | "Show more instructors" remains visible when page 1 has only inactive instructors; page 2 active instructor can be loaded and selected | Page 1 (`page=0&size=50`, 50 inactive, `active=[]`) shows "Show more instructors"; clicking loads page 2 (`page=1&size=50`, `active=["Sarah Jenkins"]`) and selects Sarah Jenkins | 2026-12-26T151854Z/07a-page1-no-active-show-more.png, 2026-12-26T151854Z/07b-page2-active-instructor.png, 2026-12-26T151854Z/verify-dpp-106.log (Run 2026-12-26T15:18:54Z) | pass |
| AC4 | No active instructors on any page | Page says no active instructors are available and submit cannot succeed | "No active instructors are available." displayed and Create batch button disabled | 2026-12-26T151854Z/08-no-active-instructors.png (Run 2026-12-26T15:18:54Z) | pass |
| AC5 | Server returns 409 `urn:dpp:inactive-course` | Inactive course message shown and form values stay | Alert "This course is inactive. Activate it before creating a batch." displayed; start/end dates and instructor preserved | 2026-12-26T151854Z/09-error-inactive-course.png (Run 2026-12-26T15:18:54Z) | pass |

## Verification Verdict

Verification: Verified
Passed: 6 | Failed: 0 | Not run: 0
