# Plan: Fix shared exception mapper indexing (DPP-50)

## Brief Description

Quarkus REST does not invoke any service's `@Provider` subclass of `BaseExceptionMapper` because `dpp-commons` is not Jandex-indexed, causing domain exceptions such as `InvalidCredentialsException` to fall through to `QuarkusErrorHandler` (HTTP 500) instead of returning 404/409/422 ProblemDetail responses. Index `dpp-commons` so every service registers its shared exception mapper.

## Implementation Strategy

1. Add an empty `dpp-commons/src/main/resources/META-INF/beans.xml` so Quarkus indexes `dpp-commons` at build time across all services.
2. Package and run `user-service` locally and verify `POST /api/v1/auth/login` with an unknown account returns HTTP 422 with the expected `ProblemDetail` JSON.
3. Fallback only if `beans.xml` does not resolve the HTTP 500: remove `beans.xml` and add `quarkus.index-dependency.dppc.group-id=driveplusplus` and `quarkus.index-dependency.dppc.artifact-id=dpp-commons` to `src/main/resources/application.properties` in all seven services, then re-verify.
4. Add `ExceptionMappingTest` (`@QuarkusTest`) in `user-service` covering the HTTP 422 response on `/api/v1/auth/login` and the 404/409/422/500 mapper branches without modifying the service subclasses.
5. Run the test suite across all seven services and verify Spotless formatting.
6. Update `BaseExceptionMapper` to pass `jakarta.ws.rs.WebApplicationException` through (`is WebApplicationException -> e.response` before `else`) and add HTTP regression tests in `ExceptionMappingTest` for 415 (`text/plain`) and 400 (malformed JSON) responses.
7. Log unexpected runtime exceptions with their stack trace at error level via `org.jboss.logging.Logger` in `BaseExceptionMapper`'s fallback `else` branch only (leaving domain exceptions and `WebApplicationException` unlogged and keeping the 500 `ProblemDetail` response unchanged), covered by a log-capture test in `ExceptionMappingTest`.

## Impacted Services

- Primary approach: `dpp-commons` (`META-INF/beans.xml` and `dpp-commons/src/main/kotlin/error/BaseExceptionMapper.kt`), `user-service` (new `ExceptionMappingTest.kt`), and runtime exception-mapper registration in all seven services (`user-service`, `course-service`, `appointment-service`, `test-service`, `payment-service`, `notification-preference-service`, `notification-service`).
- Fallback approach (only if needed): `application.properties` in all seven services instead of `dpp-commons/src/main/resources/META-INF/beans.xml`.
- No database migrations, no API schema changes, no changes to the seven service mapper subclasses.

## Architecture Justification

- Adding an empty `META-INF/beans.xml` to `dpp-commons` is the standard Quarkus mechanism for indexing a shared library jar once at the source instead of duplicating `quarkus.index-dependency` configuration in every consuming service.
- Per-service `quarkus.index-dependency` properties are kept strictly as a fallback if Gradle workspace module indexing does not pick up `beans.xml` during `quarkusBuild`.
- Passing `WebApplicationException` through via `e.response` in `BaseExceptionMapper` preserves the framework 4xx behavior (such as 415 Unsupported Media Type and 400 Bad Request) that existed before the shared mapper was registered, while keeping domain exceptions mapped to 404/409/422 ProblemDetail and unexpected runtime errors mapped to 500.

## Risk Assessment

- Indexing `dpp-commons` exposes its classes (`BaseExceptionMapper`, `BaseJpaEntity` with `@MappedSuperclass`, `AbstractRabbitMqEventPublisher`) to Jandex/ArC across all seven services. Running the full test suite (which executes `@QuarkusTest` in every service) guards against unexpected duplicate beans or Hibernate metadata regressions.
- Regression found during Codex review and reproduced on packaged `user-service`: registering `BaseExceptionMapper : ExceptionMapper<RuntimeException>` caused JAX-RS/Quarkus framework HTTP exceptions (such as `text/plain` -> 415 and malformed JSON -> 400 on `POST /api/v1/auth/login`) to hit the catch-all `else -> 500` branch instead of returning their framework 4xx status codes.
- Swallowed logging found during Codex review of `4586161`: registering `BaseExceptionMapper` meant unexpected runtime exceptions hit `else -> problem(500, "Unexpected error")` silently instead of reaching `QuarkusErrorHandler`, hiding stack traces from operators. Logging `log.error("Unexpected error", e)` in the `else` branch preserves diagnostics without exposing details to clients.
- Shared local Postgres and RabbitMQ instances are in use by parallel work; tests must not alter container state.

## Execution Checklist

- [x] Switch to branch `fix/DPP-50-fix-shared-exception-mapper` from `origin/main` (including commit `af11775`).
- [x] Create empty `dpp-commons/src/main/resources/META-INF/beans.xml`.
- [x] Build and run packaged `user-service` on port 18080 and verify wrong-password `POST /api/v1/auth/login` returns HTTP 422 with expected `ProblemDetail` JSON (verified: `beans.xml` worked).
- [x] Add `user-service/src/test/kotlin/org/rnair/driveplusplus/userservice/web/providers/ExceptionMappingTest.kt`.
- [x] Run full test suite across all seven services and verify every service starts and passes.
- [x] Run `.\gradlew.bat spotlessKotlinCheck` (applying formatting with `spotlessKotlinApply` if needed).
- [x] Commit all changes (including updated plan) and push branch to origin.
- [x] Pass `WebApplicationException` through `BaseExceptionMapper` via `e.response`.
- [x] Rebuild packaged `user-service` and verify the request matrix on port 18080 returns 422, 415, and 400.
- [x] Add RestAssured HTTP regression tests for 415 (`text/plain`) and 400 (malformed JSON) in `ExceptionMappingTest` and verify via mutation check.
- [x] Run full test suite across all seven services (`.\gradlew.bat test --rerun-tasks`) and verify Spotless formatting (`spotlessKotlinApply` and `spotlessKotlinCheck`).
- [x] Commit follow-up changes (including updated plan) and push `fix/DPP-50-fix-shared-exception-mapper`.
- [x] Log unexpected exceptions at error level with stack trace in `BaseExceptionMapper` fallback branch only.
- [x] Add log-capture test in `ExceptionMappingTest` (fallback logs `Level.SEVERE` with `thrown` while returning 500 `ProblemDetail`, domain and framework exceptions do not log) and verify via mutation check.
- [x] Run full test suite across all seven services (`.\gradlew.bat test --rerun-tasks`), run Spotless (`spotlessKotlinApply` and `spotlessKotlinCheck`), and re-verify packaged `user-service` request matrix (422, 415, 400).
- [x] Commit logging fix (including updated plan) and push `fix/DPP-50-fix-shared-exception-mapper`.
