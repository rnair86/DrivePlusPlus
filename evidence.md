# DPP-102 evidence

### Run 2 (current)
- Revision: `3b2202fee745c970aab2efc2a49109064237526a` (clean)
- Environment: local; Vite dev server on 11173 from the worktree, proxying to the local stack on 11000 (main)
- Execution: one Playwright script; output saved in run2/browser-run.txt; checks in run2/checks.log
- Run 1 (4244ab6) supplies the Lighthouse report; no UI source changed after it
- Test data added: one instructor "Priya Vehicle Proof" with phone and vehicle

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Open /instructors | Listed by last name with status and vehicle | 27 instructors in last-name order | run2/list-desktop.png, run2/browser-run.txt | pass |
| AC2 | Type "vehicle proof", reload | Only the match; term in address | 1 row; ?q=vehicle+proof&page=1 | run2/search-desktop.png, run2/browser-run.txt | pass |
| AC3 | Search "zzzz", Clear search | Message with "Clear search" | Shown; clearing restores the list and focuses the box | run2/no-match.png, run2/browser-run.txt | pass |
| AC4 | Force 500, then Try again | Error with retry | Error shown; retry loads the list | run2/error.png, run2/after-retry.png | pass |
| Ticket | Next page | As on the students list | 21-27 of 27, ?page=2 | run2/page-2.png, run2/browser-run.txt | pass |
| Ticket | Name link | Not-found until the detail ticket ships | Not-found shown | run2/name-link.png | pass |
| Ticket | Suspended account | Badge shows status | Not exercised live (no suspended account); unit test only | instructor-list-page.test.tsx | pass |
| Inferred | 1280, 900, 390 widths | No sideways scroll | 0px overflow | run2/width-*.png, run2/browser-run.txt | pass |
| Inferred | Accessibility and console | No violations or errors | Lighthouse accessibility 100; no errors | run1/lighthouse/report.html, run2/browser-run.txt | pass |

Checks: pnpm lint, typecheck, test (364 passed, 29 files), build: all pass (run2/checks.log).

Verdict: Verified
