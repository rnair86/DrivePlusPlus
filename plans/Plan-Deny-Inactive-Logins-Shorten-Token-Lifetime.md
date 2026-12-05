# Plan: Deny inactive account logins and shorten token lifetime (DPP-5)

## Brief Description

`AuthenticateUserUseCase` checks the password but never the account status, so `SUSPENDED` and `ARCHIVED` accounts still receive a token. Tokens also live for eight hours. Only `ACTIVE` accounts will be able to sign in, new tokens will live 15 minutes, and the JWT verification settings of all seven services will be set so expiration grace does not extend that window.

## Implementation Strategy

1. `AuthenticateUserUseCase.execute`: after the existing email lookup and password check, require `account.status == AccountStatus.ACTIVE`. Otherwise throw `InvalidCredentialsException()`. The password is verified first for every found account, so an inactive account costs the same as an active one and the failure is identical to a wrong password. `tokenIssuer.issue` is never reached for inactive accounts.
2. `SmallRyeTokenIssuer`: `Duration.ofHours(8)` becomes `Duration.ofMinutes(15)`.
3. Expiration grace. Evidence gathered from the SmallRye JWT 4.6.3 sources (the version pulled in by Quarkus 3.38.0):
   - `DefaultJWTTokenParser` passes `setAllowedClockSkewInSeconds(...)` to jose4j. It uses `expGracePeriodSecs` if greater than 0, else `clockSkew` if greater than 0, else jose4j's own default.
   - `JWTAuthContextInfo.clockSkew` defaults to 60.
   - `JWTAuthContextInfoProvider` (the CDI producer that Quarkus uses) reads `mp.jwt.verify.clock.skew` (default 60) and the deprecated `smallrye.jwt.expiration.grace` (default 0). It copies a value into the context info only when it is greater than 0.
   - Consequence to prove: `mp.jwt.verify.clock.skew=0` is not copied, so the context default of 60 survives. The real default grace is 60 seconds, and 0 does not remove it. The smallest effective value would be 1.
   - Each claim above is verified empirically with a real protected endpoint: a token that expired 5 seconds ago is sent with the default config, with `mp.jwt.verify.clock.skew=0`, with `smallrye.jwt.expiration.grace=0`, and with the chosen setting. The results are recorded in the section "Evidence" below.
4. Set the proven property explicitly in all seven `application.properties` with a one-line comment.
5. Add a test that reads every service's `application.properties` and asserts it carries that exact setting, so a new service or a copy-paste cannot drop it silently.
6. Tests in `user-service`: unit tests for the use case, `SmallRyeTokenIssuerTest` for claims and lifetime, and `@QuarkusTest` HTTP tests for login of active, suspended and archived accounts, expired-token rejection and suspend-after-login.
7. Documentation: `user-service/README.md` gets a short "Sign-in and token lifetime" section with the rollout window.

## Impacted Services

- user-service: `UserUseCases.kt`, `SmallRyeTokenIssuer.kt`, `application.properties`, README, tests.
- appointment-service, course-service, notification-preference-service, notification-service, payment-service, test-service: `application.properties` only (one JWT verification line each).
- No database migration. No API contract change. The failure response for inactive accounts is the existing response for invalid credentials, which is HTTP 422 with a `ProblemDetail` body (see `ExceptionMappingTest`), not 401.

## Architecture Justification

- The status check lives in the application use case because it is a business rule about who may authenticate. `core` and `application` get no new framework imports.
- Checking status after the password match gives wrong password, suspended and archived accounts one failure path and one cost profile, so the response never reveals that an account exists but is inactive. A missing email still returns early. That is the existing behaviour and is outside this ticket.
- A short token lifetime was chosen over refresh tokens or a revocation list. It bounds the damage of a suspended account without new state. Both alternatives are explicitly out of scope.
- Grace is configured per service in `application.properties`, the same place the other `mp.jwt.*` verification settings already live. A shared default in `dpp-commons` was not chosen because `dpp-commons` carries no configuration file today.

## Risk Assessment

- Rollout window: tokens issued before deployment keep their original `exp` (8 hours) and stay valid until it passes. This lasts up to 8 hours after the last old-version `user-service` instance stops issuing tokens. After that, the 15-minute bound applies to every live token. See the README section.
- A suspended account keeps access for up to 15 minutes after suspension (plus any remaining grace). Immediate revocation and refresh tokens are out of scope for DPP-5.
- 15-minute tokens mean clients must sign in again every 15 minutes until a refresh mechanism exists.
- Services with a skewed clock reject valid tokens sooner or later than intended. Removing grace makes clock drift between services more visible.
- Timing: a missing email returns before any password hash runs, which is the existing behaviour. Inactive accounts now run the hash, so they match the wrong-password profile.
- Quarkus tests share one local Postgres. `PanacheInstructorProfileRepositoryTest` expects an empty `instructor_profiles` table, so new tests must delete every row they create.

## Execution Checklist

- [x] Create branch `fix/DPP-5-deny-inactive-logins-and-shorten-token-lifetime` from `main`
- [x] Read SmallRye JWT 4.6.3 sources to find how `exp` grace is resolved
- [x] Start local infrastructure
- [x] Add failing use case tests for `ACTIVE`, `SUSPENDED`, `ARCHIVED`
- [x] Add the status check to `AuthenticateUserUseCase`
- [x] Add failing `SmallRyeTokenIssuerTest` (15 minute lifetime), then change the issuer
- [x] Prove grace behaviour with an expired-token HTTP test under default, `0` and chosen settings
- [x] Set the verified property in all seven `application.properties`
- [x] Add the test that checks all seven `application.properties`
- [x] Add HTTP tests: active login, suspended login, archived login, suspend after login
- [x] Update `user-service/README.md` with status rule, 15 minute lifetime and rollout window
- [x] Fill the "Evidence" section below
- [x] Run `spotlessApply`, then all seven service test tasks and `spotlessCheck`
- [x] Commit on the feature branch (no push, no PR, no Jira changes)
- [x] Address Codex review: keep `mp.jwt.verify.clock.skew=1` (documenting the 1-second SmallRye floor in Jira and PR) and resolve repo root in `JwtVerificationSettingsTest` via `settings.gradle.kts` and service directories

## Rollout Window

- Only `ACTIVE` accounts can sign in.
- Tokens issued after this change expire 15 minutes after issuance.
- Tokens issued before deployment carry their original `exp` claim (8 hours) and stay valid until it passes. That is up to 8 hours after the last old-version `user-service` instance stops issuing tokens. After that, the 15-minute bound applies to every active token.
- Refresh tokens and immediate token revocation are out of scope for DPP-5.

## Evidence

Source (smallrye-jwt 4.6.3, resolved by Quarkus 3.38.0, `quarkus-smallrye-jwt` only supplies the Bearer mechanism and uses the library's `JWTAuthContextInfo`; `quarkus-oidc` has `tenant-enabled=false`):

- `JWTAuthContextInfoProvider`: `mp.jwt.verify.clock.skew` (default 60) and deprecated `smallrye.jwt.expiration.grace` (default 0) are copied into the context only when greater than 0.
- `JWTAuthContextInfo.clockSkew` defaults to 60, so a value of 0 leaves 60 in place.
- `DefaultJWTTokenParser` passes the resulting value to jose4j `setAllowedClockSkewInSeconds`.

Runtime proof: `AuthResourceTest.tokenThatExpiredFiveSecondsAgoIsRejectedByProtectedRoute` sends a validly signed token whose `exp` passed 5 seconds ago to `GET /api/v1/students` (admin only). The same test, run against user-service with each setting:

| Setting | Result for the expired token |
| --- | --- |
| none (library default) | 200, accepted |
| `mp.jwt.verify.clock.skew=0` | 200, accepted |
| `smallrye.jwt.expiration.grace=0` | 200, accepted |
| `mp.jwt.verify.clock.skew=1` | 401, rejected |

Chosen setting: `mp.jwt.verify.clock.skew=1` in all seven services. A token can still be accepted for at most about one second after `exp`, because no value can switch the grace off completely.

Other findings:

- Login failure for invalid credentials is HTTP 422, not 401, so suspended and archived accounts also get 422. The ticket asks for the same public failure, and changing the status code would redesign an unrelated API.
- `JwtVerificationSettingsTest` reads the seven `application.properties` files and asserts the setting.

Verification (from the repo root): `spotlessApply`, then `:appointment-service:test :course-service:test :notification-preference-service:test :notification-service:test :payment-service:test :test-service:test :user-service:test spotlessCheck`. Result: build successful. Test counts: appointment 24, course 41, notification-preference 20, notification 21, payment 21, test 22, user 114, no failures.
