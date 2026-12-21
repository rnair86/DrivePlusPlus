# DPP-81 verification evidence

## Verification Context

### Run 2026-12-21T21:27:00Z
- Revision: `0fdaaa3c34ccdc148e62a1c8627896d208733854` (clean: `git status --porcelain` empty in `.worktrees/DPP-81-auth-rate-limit-bounds`)
- Environment: local — Traefik `dpp_traefik` serving worktree `local/traefik/dynamic.yml` (auth-rate-limit), user-service image `dpp/user-service` rebuilt from PR revision via `:user-service:quarkusBuild -x test` and recreated 21:25:02Z (Flyway: schema up to date, no migration necessary), Postgres `dpp_postgres`/identity DB (36 accounts, incl. `e2e-admin@example.test` with 0 refresh-token rows at baseline)
- Execution: `verify-DPP-81.ps1 -OutDir <proof-dir>/2026-12-21T212700Z -RealEmail 'e2e-admin@example.test'` (rerunnable; file-based curl bodies; AC1/AC4/AC3 first, AC2 burst last)
- Artifacts: `<proof-dir>/2026-12-21T212700Z/` (per-scenario response bodies/headers, `ac2-burst-tally.txt`, `verify.log`, `unit-AuthResourceTest.xml`)

## Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Normal `POST /api/v1/auth/login` (bad creds) via Traefik is forwarded to user-service | 422 from user-service, not 429/502 | 422 `Invalid email or password` | 2026-12-21T212700Z/ac1-login.json + .headers (Run 2026-12-21T21:45:00Z) | pass |
| AC1 | Normal `POST /api/v1/auth/refresh` without cookie via Traefik is forwarded | 401 from user-service, not 429/502 | 401, refresh cookie cleared | 2026-12-21T212700Z/ac1-refresh.json + .headers (Run 2026-12-21T21:45:00Z) | pass |
| AC1 | Normal `POST /api/v1/auth/logout` without cookie via Traefik is forwarded | 204 from user-service, not 429/502 | 204 | 2026-12-21T212700Z/ac1-logout.json + .headers (Run 2026-12-21T21:45:00Z) | pass |
| AC2 | Burst of 60 `POST /api/v1/auth/refresh` from one IP via Traefik | 429 once the `auth-rate-limit` burst is exceeded | 36x401 then 24x429 | 2026-12-21T212700Z/ac2-burst-tally.txt (Run 2026-12-21T21:45:00Z) | pass |
| AC3 | `POST /api/v1/auth/login` with 256-char email via Traefik | 422, no session created | 422 generic error | 2026-12-21T212700Z/ac3-big-email.json + .headers (Run 2026-12-21T21:45:00Z) | pass |
| AC3 | `POST /api/v1/auth/login` with real account email + 129-char password via Traefik | 422, no `dpp_refresh` cookie, no new refresh-token row | 422, no `dpp_refresh` in Set-Cookie, refresh-token count still 0 (baseline 0) | 2026-12-21T212700Z/ac3-big-password.json + .headers; identity DB count query (Run 2026-12-21T21:45:00Z) | pass |
| AC3 | Oversized login never reaches `AuthenticateUser`/bcrypt (unit proof on PR revision) | `verify(exactly = 0)` passes | AuthResourceTest 19/19 green incl. rejection, exact-256/255/128 boundary tests | 2026-12-21T212700Z/unit-AuthResourceTest.xml; CI test job on PR #71 green | pass |
| AC4 | `GET /api/v1/students` and `GET /api/v1/users` via Traefik | Routed via `user` router, 401 (no token), never 429 | 401 / 401 | 2026-12-21T212700Z/ac4-routes.txt (Run 2026-12-21T21:45:00Z) | pass |

## Verification Verdict

```
Verification: Verified
Passed: 8 | Failed: 0 | Not run: 0
```
