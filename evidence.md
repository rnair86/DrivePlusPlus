# DPP-76 evidence

## Verification Context

### Run 2026-12-24T00:55:00Z
- Revision: `9434988c11aa569fdf14a650d71f308aad13df79` (browser runs were made on the same tree before it was committed)
- Environment: local; Vite dev server on http://localhost:5176 proxying to the local Compose stack; Chrome through DevTools MCP and Playwright MCP
- Execution: browser actions at 1280x1024 light and 390x844 dark; `pnpm lint && pnpm typecheck && pnpm test && pnpm build`
- Artifacts: files beside this one

### Run 2 (after self-review fixes)
- Revision: `279d8b065ad9a044093f75b41dbe6733b733b0e0` (clean)
- Re-run: full checks, two-digit year, offline submit and retry. Other rows are from Run 1; the fixes do not change those paths.

## Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Adult, optional fields blank | POST sends nulls, toast, moves to /students/:id/enrol | 201, three nulls sent and stored, toast, URL /students/{id}/enrol | 05-registered-toast.png, 06-post-201.txt, 10-persisted-row.txt, 14-navigation-and-offline.txt | pass |
| AC1 | Student list cache | `['students']` invalidated | Asserted in register-student-page.test.tsx | 11-checks.log | pass |
| AC2 | Minor, blank guardian, submit | Message shown, no API call | Message shown, field focused, no POST | 03-minor-needs-guardian.png | pass |
| AC2 | Minor, blank guardian, blur | Message shown, no API call | Shown on Tab away, 0 POSTs | 08-guardian-on-blur.png, 09-playwright-a11y.txt | pass |
| AC3 | Email already registered | Values kept, message above actions | As expected (real 409) | 07-duplicate-email-mobile-dark.png | pass |
| AC4 | Double click while saving | One request | Button disabled with spinner, one POST | 04-saving.png, 06-post-201.txt | pass |
| Edge | Half-typed date of birth | Rejected, not sent as null | "Enter a valid date of birth.", focus on First name | 02-half-typed-date.png | pass |
| Edge | 400, 403, 422, 500, network failure | Mapped message, input kept, no server detail | Asserted in page tests (MSW) | 11-checks.log | pass |
| Edge | Two-digit birth year | Rejected | Run 2: rejected (was accepted as 0012 before the fix) | 12-two-digit-year.png | pass |
| Edge | Submit while offline | Fails at once, nothing sent later | Run 2: error shown, no resend (was stuck, then sent on reconnect) | 13-offline-error.png, 14-navigation-and-offline.txt | pass |
| A11y | axe WCAG 2.2 AA, light and dark with errors | No violations | None | 09-playwright-a11y.txt | pass |
| Layout | Matches mockup, no overflow at 390px | Same structure | Matches; differences listed in PR | 01-desktop-light.png, 07-duplicate-email-mobile-dark.png | pass |

Verification: Verified. Passed: 12, failed: 0, not run: 0.
