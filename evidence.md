### Run 2026-12-23T00:52:33Z
- Revision: `565445cc60202aa8392df6833b661f2164dd0c4f` (clean)
- Environment: local Docker. Traefik on :8000, office container built from this revision, user-service against a disposable database with a synthetic admin
- Execution: `pnpm --filter office e2e` (installed Chrome, headless); `shots.mjs` (screenshots at 1440, 1000 and 390px)
- Frontend: lint, typecheck, test (167 passed), build pass
- Artifacts: `run1/`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | ADMIN visits `/` | Lands on `/students` in the shell, only Students in navigation | `/students`; one item (also asserted in shell.test.tsx) | run2/shots.log, run2/desktop-light.png | pass |
| AC2 | Choose Dark, reload with app scripts blocked, system set to light | `data-mode=dark` set by the inline script | As expected | run2/e2e.log (auth.spec.ts) | pass |
| AC3 | Sign in, reload, sign out, axe in light and dark | All pass, no serious or critical violations | 1 passed | run2/e2e.log | pass |
| Ticket plan | Widths 1440 / 1000 / 390 | 240px sidebar / icon rail with tooltip / drawer, no horizontal overflow | 240 / 56 / drawer, no overflow | run2/shots.log, run2/*.png | pass |
| Ticket plan (inferred) | Keyboard opens mode menu and picks a mode | Mode changes | Dark applied | run2/shots.log | pass |
| Ticket plan (inferred) | Console during the screenshot run | No errors or CSP violations after sign-in | None | run2/shots.log | pass |

Note: the console list is cleared after sign-in, because the refresh call before sign-in returns an expected 401.

### Run 2026-12-23T00:59:46Z
- Revision: `06c88ebbf169205a803eebaf843c2be09e2b2755` (clean)
- Environment and execution: as above, rerun after the review fixes. `auth.spec.ts` now also scans the tablet rail and the phone drawer with axe, and ran 10 times in a row (10 passed).
- Found and fixed during this run: axe caught the sign-in button mid cross-fade after a mode change (contrast 4.03). Mode changes now apply with colour transitions off.
- Mutation check: removing the inner error boundary makes router.test.tsx fail.
- Frontend: lint, typecheck, test (168 passed), build pass.
- Artifacts: `run2/` (these supersede the `run1/` links in the table above)

### Run 2026-12-23T01:01:52Z
- Revision: `a78fecc553363e4dc5e87fb7e7436bf246f58e96` (clean)
- Change since the previous run: icon tooltips show on keyboard focus only; the sign-out banner is one sentence.
- Rerun: lint, typecheck, test (168 passed), build, e2e 3 of 3, screenshot script. No tooltip left after choosing a mode or a drawer link.
- Artifacts: `run2/tooltip.log`, `run2/e2e-final.log`, refreshed `run2/*.png` and `run2/shots.log`
- Known gap: the account menu shows the email only until the first reload. The token has no email claim and there is no current-user endpoint.
