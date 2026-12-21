# Plan: DPP-62 - Add Refresh Token Sign-In Sessions to user-service

## Brief Description
Make `POST /api/v1/auth/login` issue an `HttpOnly`, `Secure`, `SameSite=Strict` refresh token cookie (`dpp_refresh`) alongside the existing 15-minute JWT access token, and add `POST /api/v1/auth/refresh` (with token rotation and replay detection) and `POST /api/v1/auth/logout`. Account suspension or archival revokes all refresh tokens for that user inside the same transaction.

## Implementation Strategy
Enforce a strict locking rule: login, refresh, logout, and account status changes each lock the user's `user_accounts` row (`SELECT ... FOR UPDATE`) inside a single JTA transaction before reading account status or mutating `refresh_tokens`.

- **S1 (Schema & Repository):** Add Flyway `V1.3.0__Create_refresh_tokens.sql`, pure Kotlin `RefreshToken` model and `RefreshTokenCodec` (32-byte `SecureRandom` base64url + SHA-256 hex), `RefreshTokenRepository` port, `findByIdForUpdate` / `findByEmailForUpdate` on `UserAccountRepository`, JPA entity/mapper/Panache repositories, and test fixture cleanup ordering. `PanacheRefreshTokenRepository.findById` bypasses the Hibernate L1 cache so concurrent refresh detects a committed `replaced_at`.
- **S2 (Login & Status Revocation):** Update `AuthenticateUserUseCase` (with new `AuthenticateUser` port + transactional `AuthenticateUserAdapter`) to lock by email, check password and `ACTIVE` status, delete expired tokens for the user, and insert a new token family. Update `UpdateAccountStatusUseCase` and `UpdateAccountStatusAdapter` to lock by id and revoke all tokens when the new status is not `ACTIVE`.
- **S3 (Refresh & Logout Use Cases):** Add `SessionUseCases.kt` with `RefreshSessionUseCase` (conditional `claimForReplacement`; on replay, revoke the whole family and return `RefreshResult.Unauthorized` so JTA commits the revocation) and `LogoutSessionUseCase` (revoke the presented token's family), plus transactional adapters in `SessionAdapters.kt`.
- **S4 (HTTP Endpoints & Integration Tests):** Configure public permissions for `POST /api/v1/auth/refresh` and `POST /api/v1/auth/logout` and `dpp.auth.refresh-token.lifetime=12h` in `application.properties`. Update `AuthResource` to set/clear `dpp_refresh`, enforce `X-DPP-CSRF: 1` (403 otherwise), emit `Cache-Control: no-store` on login/refresh 200s, and return identical 401 `ProblemDetail` payloads for all refresh failures. Add unit and `@QuarkusTest` integration tests including concurrent refresh and concurrent suspension races.

## Impacted Services
- `user-service` (Flyway `V1.3.0__Create_refresh_tokens.sql`, `core`, `application`, `infrastructure`, `web`, `application.properties`, tests)
- PostgreSQL `identity` database (new `refresh_tokens` table with `user_id` and `family_id` indexes)
- Local Docker image for `user-service` (must be rebuilt after migration)

## Architecture Justification
- **Pessimistic user-row lock (`FOR UPDATE`) + conditional `claimForReplacement`:** Prevents a race where login or refresh inserts a new token concurrently with suspension or logout.
- **Returning `RefreshResult.Unauthorized` instead of throwing:** Guarantees the JTA transaction commits the family revocation even when the HTTP response is 401.
- **SHA-256 token hash only:** Raw 256-bit `SecureRandom` tokens are never persisted or logged.
- **Clean Architecture:** All `core` and `application` code stays free of `jakarta.*`, `io.quarkus.*`, and `io.smallrye.*` imports.

## Risk Assessment
- **Stale Hibernate L1 cache:** Reading the token before acquiring `user_accounts` `FOR UPDATE` could cache `replaced_at = null`. Mitigated by bypassing L1 cache in `PanacheRefreshTokenRepository.findById`.
- **Flyway local image drift:** Applying `V1.3.0` during tests against the shared local Postgres requires rebuilding and recreating the `user-service` Docker container.
- **Cookie attributes:** Verify raw `Set-Cookie` headers emit `dpp_refresh`, `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`, and `Max-Age`.
- **Expired bearer tokens on public paths:** Clients must omit `Authorization` when calling `/refresh` and `/logout`; tests verify public access without bearer tokens.

## Execution Checklist
- [x] S1: Create `V1.3.0__Create_refresh_tokens.sql`, `RefreshToken`, `RefreshTokenCodec`, `RefreshTokenRepository`, locking reads on `UserAccountRepository`, JPA/Panache implementations, and fixture cleanup updates (TDD)
- [x] S2: Update `AuthenticateUserUseCase` (with `AuthenticateUserAdapter`) and `UpdateAccountStatusUseCase` (with `UpdateAccountStatusAdapter`), remove `UseCaseProducers.authenticateUserUseCase`, and update unit/bootstrap tests (TDD)
- [x] S3: Add `RefreshSessionUseCase`, `LogoutSessionUseCase`, transactional adapters, and `SessionUseCasesTest` (TDD)
- [x] S4: Update `application.properties`, `AuthResource`, and `AuthResourceTest` covering all 12 acceptance criteria and concurrency tests (TDD)
- [x] Verify `:user-service:test`, `:user-service:spotlessCheck`, and zero framework imports in `core`/`application`
- [x] Rebuild `user-service` (`quarkusBuild -x test`) and recreate Docker container; collect live `prove-it-works` evidence
- [ ] Commit and pass Stage 1 (internal self-review) and Stage 2 (external Cursor review)
- [ ] Publish evidence to `proof/DPP-62` and open PR against `main`
