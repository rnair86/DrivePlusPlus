# DPP-67 evidence

### Run 2026-12-22T07:35Z
- Revision: `bd1fbff9882caab10da1f208718d152feeb39df0` (clean)
- Environment: local; Windows 11, Node 26.8.2, Bun 1.4.5, pnpm 12.21.0; local Docker stack behind Traefik :8000
- Execution: `bash verify.sh` on a fresh clone; `pnpm dev` and `vite preview` driven with Playwright; `python filter.py`
- Artifacts: `run1/`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Fresh clone, frozen install, five gates | All exit 0, tree clean | All exit 0, tree clean, 57 tests passed | run1/ac1-gates.log | pass |
| AC2 | `react` in model, other feature from ui | `no-restricted-imports` errors, lint fails | Both errors, `pnpm lint` exit 1 | run1/ac2-lint-violations.log | pass |
| AC3 | Format date and instant in four browser zones | 12 Jul 2026; 9:30 AM New York | Same in all four; London override gives 2:30 PM | run1/ac3-dates-rerun.log (ac3-dates.log is invalid: TZ not passed by Git Bash) | pass |
| AC4 | Change filter selects the frontend job | true for frontend, contracts, ci.yml only | As expected | run1/ac4-filter.log | pass |
| AC4 | Drift check after a contract edit | Generated file shows as modified | `user.ts` modified | run1/ac4-drift.log | pass |
| AC4 | Job runs on GitHub with five gates | Job green on the PR | Needs the PR to exist | pending | not run |
| Inferred | System mode follows the OS live | Page turns dark without reload | Dark, `rgb(17, 20, 23)` | run1/desktop-dark.png | pass |
| Inferred | Saved choice beats the OS | Saved light under dark OS stays light | Light | run1/desktop-light.png | pass |
| Inferred | No flash before app scripts (production build) | Dark background with all JS blocked | `data-mode=dark`, `rgb(17, 20, 23)`, empty root | recorded here | pass |
| Inferred | Contrast rules in DESIGN.md | 4.5:1 text, 3:1 outlines, both modes | 14 pairs per mode, no failures | run1/tokens-light.png, run1/tokens-dark.png | pass |
| Inferred | Narrow screen | Placeholder fits 390px | Fits | run1/mobile-light.png, run1/mobile-dark.png | pass |
| Inferred | Dev proxy reaches the stack | `/api/v1/students` answers 401 | 401 | recorded here | pass |

Note: console shows one 404 for `/favicon.ico`.

Verdict: Incomplete (11 pass, 0 fail, 1 not run: the hosted CI run).

### Run 2026-12-22T07:50Z
- Revision: `3a9134671afe8e382cd3602a9a817c591c624859` (clean)
- Change since the first run: `translate="no"` and `text-balance` on the heading, empty favicon link
- Execution: `pnpm lint typecheck test build` (all exit 0); page reloaded with Playwright: no console errors
- Artifacts: `run1/after-fix-light.png`
- Unaffected scenarios keep their first-run references. The `/favicon.ico` 404 is resolved.

### Run 2026-12-22T14:55Z
- Revision: `c8fd7e2760bded6675723d550b41dc88a186c03a` (clean; gates and scripts on a fresh clone, browser on the worktree)
- Supersedes the earlier runs for every row below. Same environment.
- Execution: `bash verify2.sh`; `node ac3.mjs <zone> [school zone]` (called by verify2.sh); `python filter.py clone2/.github/workflows/ci.yml clone2`; dev server on :5199 and `vite preview` on :4199 driven with Playwright
- Artifacts: `run2/`, `verify2.sh`, `ac3.mjs`, `filter.py`

| Criterion | Scenario | Observed | Evidence | Status |
|---|---|---|---|---|
| AC1 | Fresh clone, frozen install, five gates | All exit 0, tree clean, 80 tests passed | run2/ac1-gates.log | pass |
| AC2 | `react` in model, other feature from ui | Two `no-restricted-imports` errors, `pnpm lint` exit 1 | run2/ac2-lint-violations.log | pass |
| AC3 | Date and instant in four browser zones, plus London school zone | 12 Jul 2026; 9:30 AM New York in all four; 2:30 PM London | run2/ac3-dates.log | pass |
| AC4 | Change filter selects the frontend job | true for frontend, contracts, ci.yml only | run2/ac4-filter.log | pass |
| AC4 | Drift check after a contract edit | `user.ts` shows as modified | run2/ac4-drift.log | pass |
| AC4 | Job runs on GitHub with five gates | Needs the PR | pending | not run |
| Inferred | Light and dark, 1280px and 390px | Correct background per mode, no horizontal overflow, `data-theme=default`, `data-density=compact` | run2/run2-*.png | pass |
| Inferred | System mode follows the OS live | Turns dark without reload | recorded here | pass |
| Inferred | Saved light beats a dark OS | Stays light, `rgb(246, 247, 248)` | recorded here | pass |
| Inferred | Production build with all JS blocked | `data-mode=dark`, `rgb(17, 20, 23)` | recorded here | pass |
| Inferred | Dev proxy reaches the stack | `/api/v1/students` answers 401 | recorded here | pass |
| Inferred | Console | Clean on load; the only error is the deliberately blocked script | recorded here | pass |

Contrast results from the first run stand: `src/shared/styles` is unchanged since `bd1fbff`.

Verdict: Incomplete (11 pass, 0 fail, 1 not run: the hosted CI run).

### Run 2026-12-22T15:10Z
- Revision: `09adc6532b9797297435112ef1f5ae0d27d81519` (clean, fresh clone)
- Change since the previous run: `eslint.config.js` and its test only (`git diff --stat c8fd7e2..09adc65`), so the browser rows of the previous run still apply to the same app source
- Execution: `bash verify3.sh`; `python filter.py clone3/.github/workflows/ci.yml clone3`
- Artifacts: `run3/`

| Criterion | Scenario | Observed | Evidence | Status |
|---|---|---|---|---|
| AC1 | Fresh clone, frozen install, five gates | All exit 0, tree clean, 88 tests passed | run3/ac1-gates.log | pass |
| AC2 | `react` in model, other feature from ui | Two `no-restricted-imports` errors, `pnpm lint` exit 1 | run3/ac2-lint-violations.log | pass |
| AC3 | Date and instant in four browser zones, plus London school zone | 12 Jul 2026; 9:30 AM New York in all four; 2:30 PM London | run3/ac3-dates.log | pass |
| AC4 | Change filter and drift check | Frontend job selected for frontend, contracts, ci.yml only; `user.ts` modified after a contract edit | run3/ac4-filter.log, run3/ac4-drift.log | pass |
| AC4 | Job runs on GitHub with five gates | Needs the PR; will be recorded after it opens | pending | not run |

Verdict: Incomplete (the hosted CI run is the only item not run).

### Run 2026-12-22T15:20Z
- Revision: `f71142c532291a34718aa207774b5b9a96ef0a2f` (clean, fresh clone)
- Change since the previous run: one boundary test case (`git diff --stat 09adc65..f71142c`)
- Execution: `bash verify4.sh`; `python filter.py clone4/.github/workflows/ci.yml clone4`
- Artifacts: `run4/`

| Criterion | Scenario | Observed | Evidence | Status |
|---|---|---|---|---|
| AC1 | Fresh clone, frozen install, five gates | All exit 0, tree clean, 89 tests passed | run4/ac1-gates.log | pass |
| AC2 | `react` in model, other feature from ui | Two `no-restricted-imports` errors, `pnpm lint` exit 1 | run4/ac2-lint-violations.log | pass |
| AC3 | Date and instant in four browser zones, plus London school zone | 12 Jul 2026; 9:30 AM New York in all four; 2:30 PM London | run4/ac3-dates.log | pass |
| AC4 | Change filter and drift check | Frontend job selected for frontend, contracts, ci.yml only; `user.ts` modified after a contract edit | run4/ac4-filter.log, run4/ac4-drift.log | pass |
| AC4 | Job runs on GitHub with five gates | Recorded in the PR after it opens | pending | not run |

### Run 2026-12-22T15:30Z
- Revision: `f71142c532291a34718aa207774b5b9a96ef0a2f` (PR #75 head)
- Execution: GitHub Actions `frontend` job, read with `gh api .../actions/jobs/157760001776`
- Job: https://github.com/rnair86/DrivePlusPlus/actions/runs/51090766599/job/157760001776

| Criterion | Scenario | Observed | Evidence | Status |
|---|---|---|---|---|
| AC4 | Job runs on GitHub with five gates | Job green; drift check, Lint, Typecheck, Test (89 passed), Build all succeeded | run4/ac4-hosted-ci.log | pass |

Verdict: Verified (every criterion pass at `f71142c`).
