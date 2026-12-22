### Run 2026-12-22T22:48:40Z
- Revision: `dec809b783bd349d0e1f3a1cadad411e34f142ec` (clean)
- Environment: local Docker. Traefik 3.7 on :8000, office on nginx 1.30, user-service built from this branch against a disposable database
- Execution: curl with `Host: office.localhost`; headless Chrome 160, Edge 159, Firefox 162 driven by puppeteer-core (sign in, reload)
- Artifacts: `run1/`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | GET /students on office.localhost | 200 index.html with CSP, nosniff, Referrer-Policy | 200 with all three headers, Cache-Control no-store | run2/students.log | pass |
| AC1 (inferred) | Hashed asset and missing asset | Asset cached as immutable; missing asset 404 and not cached | As expected | run2/assets.log | pass |
| AC2 | POST /api/v1/auth/login with wrong password | Answer comes from user-service | 422 "Invalid email or password" | run2/login-route.log | pass |
| AC3 | Chrome: sign in, reload | Secure cookie stored; refresh returns 200 | secure, httpOnly, Strict; refresh 200 | run2/browser-cookie.log, run2/chrome-after-reload.png | pass |
| AC3 | Edge: sign in, reload | Same | Same | run2/browser-cookie.log, run2/edge-after-reload.png | pass |
| AC3 | Firefox: sign in, reload | Same | Same | run2/browser-cookie.log, run2/firefox-after-reload.png | pass |

Notes: the refresh 401 before sign-in is expected (no session). The script captured no console messages from Firefox, so the absence of CSP errors is observed in Chrome and Edge only. The Students page is an empty placeholder on this revision.

### Run 2026-12-22T22:51:24Z
- Revision: `c7a154d5cb16e39ddba86ba7b26b98a232196527` (clean)
- Environment and execution: as above, with all scenarios rerun after the review fixes. `server_tokens off` now hides the nginx version. Request lines are included in the logs.
- Frontend: lint, typecheck, test (163 passed), build all pass. `nginx -t` passes.
- Artifacts: `run2/`
