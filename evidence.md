# DPP-69 verification

Verdict: Verified. 8 scenarios passed, 0 failed, 0 not run.

### Run 2026-12-22T20:15Z
- Revision: 82b32fb0007afd012ee6ddc9048d194fdab6cf74 (clean)
- Environment: local. user-service built from this branch (Quarkus 3.40.2.1), fresh database, disposable admin; Vite dev server at http://office.localhost:5174 proxying /api to it (not through Traefik). Chrome 160 headless.
- Execution: `uv run --no-project --with playwright python live.py <env> run3`; `... expiry.py <env>`; `pnpm lint && pnpm typecheck && pnpm test && pnpm build`
- Mockup: compared by eye with the Stitch screen HTML (screen node_6678277006be46a4b4b526eca80da4f7; Stitch returned no screenshot). Same card width, header, field order and full-width button. Differences by design docs: error banner above the button, 16px card padding, 6px control radius.
- Earlier runs on earlier commits are kept in run1/ and run2/. The FAIL line in run1/expiry.log is a script bug (it counted Vite module URLs as API calls); its requests show 401, 200, 200.

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Admin signs in with next | token in memory only, redirect to next | 200, on /students?q=ada, no token in storage or document.cookie | run3/live.log, run3/06-signed-in.png | pass |
| AC2 | Wrong password | 422 message, form stays filled | shown, fields kept | run3/03-invalid-credentials.png | pass |
| AC3 | Instructor signs in (STUDENT by unit test only) | logout called, wrong-role message | logout 204 with CSRF header, cookie cleared | run3/04-wrong-role.png, run3/live.log | pass |
| AC4 | Two simultaneous 401s (401 injected in browser, refresh real) | one refresh with CSRF, no Authorization; both retry | 1 refresh, both 200 | run3/live.log | pass |
| AC4 | Two tabs refresh at once | no replay, session survives | both 200, alive after reload | run3/live.log | pass |
| AC4 | Real token expiry after 17 minutes, nothing injected | 401, one refresh, retry 200 | 401, refresh 200, 200 | run3/expiry.log | pass |
| AC5 | next=https://evil.example and /.//evil.example | /students | both /students | run3/live.log | pass |
| Extra | Empty submit, network error, reload, not-found, sign-out across tabs, cookie flags, dark focus ring, 390px | per design | as expected | run3/live.log, run3/*.png | pass |

Gates: lint, typecheck, 162 tests and build passed (run3/gates.log).
