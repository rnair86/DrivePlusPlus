# Plan: Remove the built-in administrator credential from startup (DPP-3)

## Brief Description

`UserBootstrapService` creates an active admin with a password written in the source (`admin@driveplusplus.com` / `testPassword`) whenever the account table is empty. Replace the fixed values with deployment-supplied configuration, create the admin only when both values are present, and make the creation safe when several replicas start at once.

## Implementation Strategy

1. Add two optional settings, `dpp.bootstrap.admin.email` and `dpp.bootstrap.admin.password`. Quarkus maps the environment variables `DPP_BOOTSTRAP_ADMIN_EMAIL` and `DPP_BOOTSTRAP_ADMIN_PASSWORD` to them, so no entry in `application.properties` is needed except a test-profile value. The settings stay unset in every other profile.
2. Inject both into `UserBootstrapService` as `Optional<String>`. A blank value counts as absent.
3. Startup flow, all inside the existing `@Transactional` observer:
   1. Take a PostgreSQL transaction-scoped advisory lock (`pg_advisory_xact_lock`). A second replica waits here until the first commits, then sees a non-empty table and does nothing.
   2. If the table is not empty, return. Existing accounts are never touched.
   3. If either setting is missing, log a warning that names the setting keys only, and return.
   4. Hash the password with the existing `PasswordHasher` and save an active `ADMIN`.
4. The lock lives behind a new `UserAccountRepository.acquireBootstrapLock()` method, implemented in `PanacheUserAccountRepository` with a native query. The application service stays free of SQL.
5. `AuthResource` needs no change. Sign-in with the bootstrapped credentials is proven by a test that calls the real `AuthenticateUserUseCase`.
6. Pass the two variables through `local/docker-compose.services.yml` for the user-service container as `${VAR:-}`, so the local stack keeps working without any secret in the repository.
7. Rewrite the "Default admin" section of `user-service/README.md`: how to inject the credentials, remove them after the first start, and rotate the legacy `admin@driveplusplus.com` / `testPassword` account on installations that already used it.

## Impacted Services

- user-service: `UserBootstrapService`, `UserAccountRepository`, `PanacheUserAccountRepository`, `application.properties` (test profile), README, tests.
- `local/docker-compose.services.yml`: user-service environment only.
- No database migration. No API contract change. Other services are unaffected.

## Architecture Justification

- A database advisory lock is the smallest guard that works for any number of replicas. The alternatives were weaker. A catch of the unique-email violation would abort the losing replica's transaction mid-startup. A Flyway migration cannot read a runtime secret. An external leader election is far more than one row needs.
- The lock is exposed through the repository port, so the application layer keeps its current shape. DPP-40 will move framework wiring out of this class later, and this change does not make that harder.
- Configuration through the standard environment mapping matches how `POSTGRES_HOST` and `RABBITMQ_HOST` are already supplied.

## Risk Assessment

- Existing installs keep the legacy account with the old password. The ticket forbids changing it at startup, so the README documents a manual rotation.
- With no credentials set on an empty database the service starts with no admin and nobody can log in. This is intended and logged as a warning.
- `pg_advisory_xact_lock` is PostgreSQL specific. The project already standardises on PostgreSQL.
- A native query that returns `void` may not map through Hibernate. Verify against the real database before relying on it.
- The password is supplied as an environment variable, which is visible to anyone who can inspect the container. A mounted secret or secret manager is the stronger option and is out of scope here.
- Logs must never include the password or the email.

## Execution Checklist

- [x] Run the existing `:user-service:test` suite against local Postgres to get a baseline.
- [x] Prove the lock query runs through Hibernate and blocks a second session.
- [x] Add `acquireBootstrapLock()` to the repository interface and Panache implementation, with a repository test.
- [x] Rewrite `UserBootstrapService` to read the two settings and follow the startup flow.
- [x] Add `UserBootstrapServiceTest` covering: both settings set, missing email, missing password, blank values, non-empty table, lock taken before the count check, no secret in logs.
- [x] Add a Quarkus test that bootstraps an empty table and signs in through `AuthenticateUserUseCase`.
- [x] Add the test-profile settings to `application.properties`.
- [x] Update `local/docker-compose.services.yml`.
- [x] Rewrite the README "Default admin" section including the rotation steps.
- [x] Run `.\gradlew.bat :user-service:test` and the formatter/lint tasks. All green.
- [x] Commit, run the Codex and Cursor reviews, fix valid findings.
- [x] Open the PR against `main` (PR #1).
