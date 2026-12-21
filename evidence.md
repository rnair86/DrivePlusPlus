# Evidence: DPP-62 - Refresh Token Sign-In Sessions

### Run 2026-12-21T15:08:00Z
- Revision: `21428c5b9246aecd69df6b0dcaa8b323b7e52549` (clean)
- Environment: local Docker (`dpp_local_services-user-service-1` at `http://localhost:8080`, PostgreSQL 18.7, Flyway `v1.3.0`) and `@QuarkusTest` suite against local PostgreSQL
- Execution:
  - `.\gradlew.bat :user-service:spotlessCheck :user-service:test` (BUILD SUCCESSFUL, 194/194 tests passed)
  - `.\gradlew.bat :user-service:quarkusBuild -x test` and `docker compose -f local/docker-compose.services.yml up -d --build --no-deps user-service`
  - `pwsh -NoProfile -File 2026-12-21T150800Z/verify-live.ps1` (LIVE VERIFICATION PASSED)
- Artifacts:
  - `2026-12-21T150800Z/live-http-verification.log`
  - `2026-12-21T150800Z/verify-live.ps1`

## Evidence Table

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Active account logs in with right password | 200 with 15-min JWT and `dpp_refresh` cookie (`HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`, `Max-Age`) | 200, 900s JWT accepted by `/api/v1/students`, `Set-Cookie` has `Path=/api/v1/auth;Max-Age=43199;Secure;HttpOnly;SameSite=Strict` | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.activeAccountLogsInAndReceivesFifteenMinuteTokenAndRefreshCookie` (Run 2026-12-21T15:08:00Z) | pass |
| AC2 | Valid cookie refreshes session | 200 with new JWT accepted by protected routes, different cookie, same `expires_at` | 200, new cookie differs from old, protected route returns 200, DB `expires_at` preserved | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.validCookieRefreshesTokenWithNewCookieAndSameExpiry` (Run 2026-12-21T15:08:00Z) | pass |
| AC3 | Wrong password on login | Unchanged 422 response, no cookie, no DB row | 422 with identical `ProblemDetail`, `hasSetCookie=False`, 0 rows inserted | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.suspendedAndArchivedAccountsAndWrongPasswordCreateNoCookieOrRow` (Run 2026-12-21T15:08:00Z) | pass |
| AC4 | Missing, unknown, or expired cookie on refresh | 401 with same `ProblemDetail` and cleared cookie (`Max-Age=0`) | All three return 401, identical `ProblemDetail` body, `Max-Age=0` | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.missingUnknownAndExpiredRefreshCookiesReturnSame401AndClearCookie` (Run 2026-12-21T15:08:00Z) | pass |
| AC5 | Replay replaced token | 401 and newest token of that sign-in also returns 401 | Replayed cookie returned 401 and cleared cookie; newest cookie subsequently returned 401 | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.replayingReplacedTokenReturns401AndRevokesWholeFamily` (Run 2026-12-21T15:08:00Z) | pass |
| AC6 | Two concurrent refresh calls with one token | Exactly one 200, one 401, and new token no longer refreshes | Passed: 1x 200, 1x 401, follow-up refresh with winning token returned 401 + cleared cookie | `AuthResourceTest.concurrentRefreshCallsWithSameTokenEndWithWholeFamilyRevoked` (Run 2026-12-21T15:08:00Z) | pass |
| AC7 | Missing or invalid `X-DPP-CSRF` header | 403 and no DB row changes | Both refresh and logout returned 403; token count unchanged and still refreshable | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.refreshAndLogoutRequireCsrfHeaderAndLeaveTokensUntouched` (Run 2026-12-21T15:08:00Z) | pass |
| AC8 | Suspension concurrent with login or refresh | No unrevoked token remains for that user | Passed across 5 login races and 5 refresh races via `PATCH /api/v1/users/{id}/status`: 0 unrevoked tokens remained | `AuthResourceTest.concurrentSuspensionWithLoginOrRefreshLeavesNoUnrevokedTokens` (Run 2026-12-21T15:08:00Z) | pass |
| AC9 | Login or refresh success headers | `Cache-Control: no-store` | Both login and refresh returned `Cache-Control: no-store` | `2026-12-21T150800Z/live-http-verification.log` (Run 2026-12-21T15:08:00Z) | pass |
| AC10 | Suspended or archived account tries to refresh (even after reactivation) | 401 | Passed for both `SUSPENDED` and `ARCHIVED` via `PATCH /api/v1/users/{id}/status`, including after reactivation to `ACTIVE` | `AuthResourceTest.suspendedOrArchivedAccountCannotRefreshEvenAfterReactivation` (Run 2026-12-21T15:08:00Z) | pass |
| AC11 | Logout while signed in and without cookie | 204 and old cookie returns 401; logout without cookie also 204 | Both returned 204 + cleared cookie; old cookie returned 401 | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.logoutRevokesCurrentSignInWithoutAffectingAnotherSignIn` (Run 2026-12-21T15:08:00Z) | pass |
| AC12 | Two separate sign-ins of one user; logout one | Other session still refreshes | Session 1 returned 401 after logout; session 2 returned 200 | `2026-12-21T150800Z/live-http-verification.log` + `AuthResourceTest.logoutRevokesCurrentSignInWithoutAffectingAnotherSignIn` (Run 2026-12-21T15:08:00Z) | pass |

## Verification Verdict
Verification: Verified
Passed: 12 | Failed: 0 | Not run: 0
