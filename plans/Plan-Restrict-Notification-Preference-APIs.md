# Plan: Restrict notification preference APIs to the account owner (DPP-8)

## Brief Description

The three preference routes under `/api/v1/users/{userId}/preferences` (list, bulk upsert, toggle) require authentication but do not check that the caller owns the target preferences. Any signed-in caller can read or change another account's settings. Restrict all three to the account owner: the JWT subject must equal the path `userId`. Administrators get no bypass and receive 403 for another account. Unauthenticated callers keep receiving 401.

## Implementation Strategy

1. Annotate `PreferenceResource` with `@Authenticated` and inject `io.quarkus.security.identity.SecurityIdentity` through the constructor.
2. Add a private `requireOwner(userId)` in the resource. It reads `(securityIdentity.principal as? JsonWebToken)?.subject`, parses it as a UUID, and compares it with the path `userId`. It throws `jakarta.ws.rs.ForbiddenException` on mismatch, a non-UUID subject, or a non-JWT principal. No role is consulted.
3. Call `requireOwner(userId)` first in `list`, `upsert`, and `toggle`, before any use case runs, so a rejected call never reads the target user's settings, writes rows, or publishes `preference.updated`.
4. SmallRye JWT rejects tokens without `sub` at authentication time (401), so the resource only handles present subjects.
5. Tests in `PreferenceResourceTest.kt`:
   - Unit tests build the resource with mocked use cases and a mocked `SecurityIdentity`. They cover owner success for all three routes, and mismatch, non-UUID, null subject, and non-JWT principal rejection with `verify(exactly = 0)` on every use case.
   - `@QuarkusTest` HTTP tests use an ephemeral RSA key `QuarkusTestResourceLifecycleManager` (`JwtTestKeyResource`, same pattern as `user-service`) and `io.smallrye.jwt.build.Jwt` tokens with issuer `user-service`. They cover: 200 for owner as STUDENT, INSTRUCTOR, and ADMIN on list, upsert, and toggle; 403 for cross-account STUDENT, INSTRUCTOR, and ADMIN on all three routes; 403 for a non-UUID `sub`; 401 for no token, an invalid token, and a token missing `sub`.
   - Rejected writes leave `notification_preferences` rows unchanged (compared before and after) and publish no `preference.updated` message. A private auto-delete queue bound to `dpp.events` with routing key `preference.updated` through the RabbitMQ admin user captures messages, and owner writes are asserted to arrive (positive control) while rejected writes produce none.
   - `@AfterEach` deletes every row created for the test user ids through `EntityManager` in a transaction.

## Impacted Services

- `notification-preference-service` only.
  - `web/api/PreferenceResource.kt` (annotation, `SecurityIdentity` constructor parameter, owner check).
  - `src/test/.../web/api/PreferenceResourceTest.kt` (extended), new test helpers `JwtTestKeyResource.kt` in the same test package.
- No change to `core` or `application` layers, migrations, `dpp-commons`, `build-logic`, build files, other services, or dependencies.
- Behavior change for API clients: callers that managed other users' preferences, including ADMIN, now receive 403.

## Architecture Justification

- The check lives at the REST boundary so `core` and `application` stay free of Quarkus and security imports, matching Clean Architecture and the `StudentResource` pattern in `user-service`.
- `SecurityIdentity` is injected instead of `JsonWebToken` because `quarkus-oidc` is on the classpath and, with `quarkus.oidc.tenant-enabled=false`, its producer returns `NullJsonWebToken` for CDI-injected `JsonWebToken` while SmallRye JWT authenticates the request. The authenticated principal itself is the real `JsonWebToken`.
- Using the `sub` claim directly matches how `user-service` issues tokens (`subject(userId)`), and avoids ambiguity with `upn` or `Principal.getName()`.
- Checking ownership before any use case call prevents existence leakage and any side effects for rejected callers.
- A per-resource `@Authenticated` complements the existing `/api/*` HTTP permission policy so the resource stays protected even if the path policy changes.

## Risk Assessment

- `@Authenticated` plus the HTTP path policy both return 401 for anonymous callers. Tests assert 401 rather than assuming it.
- A CDI-injected `JsonWebToken` would be empty under this classpath. Tests with real Bearer tokens prove `SecurityIdentity` carries the verified subject.
- `mp.jwt.verify.publickey.location=publicKey.pem` is not present in `src/main/resources`. The test resource overrides it with a generated key, so no committed secrets and no new dependency (`smallrye-jwt-build` already arrives via `quarkus-smallrye-jwt`).
- The RabbitMQ probe uses the broker admin user at `localhost`, matching the existing `user-service` probe, and requires the local compose stack. A private exclusive auto-delete queue avoids touching `notif.q.preference-updates`. A positive control prevents a silent never-receives false pass.
- Test rows must be removed even on failure. `@AfterEach` deletes by tracked user ids so `PanacheNotificationPreferenceRepositoryTest` assertions about row counts are unaffected.
- Any client that managed another user's preferences through this API, including an admin tool, now gets 403. This is the intended behavior change.

## Execution Checklist

- [x] Fetch DPP-8 and comments, move DPP-8 to In Progress.
- [x] Rename the worktree branch to `fix/DPP-8-restrict-notification-preference-apis`.
- [x] Create and commit this plan file before editing code.
- [x] Add `JwtTestKeyResource.kt` test helper.
- [x] Add unit tests for ownership rejection (zero use case calls) and owner success, and confirm they fail against the current resource.
- [x] Add `@Authenticated`, `SecurityIdentity` injection, and `requireOwner` to `PreferenceResource.kt`.
- [x] Add HTTP integration tests (200 owner, 403 cross-account for all roles, 403 non-UUID sub, 401 cases, unchanged rows, zero events for rejected writes, positive control event on owner write).
- [x] Run `spotlessKotlinApply`, then `spotlessCheck`, `testClasses`, and `build -x test`.
- [x] Run `:notification-preference-service:test --rerun-tasks` with 0 failures and 0 skipped.
- [x] Audit changed files (no em-dashes or emojis, no secrets, no build changes) and commit.
