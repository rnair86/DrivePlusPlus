# Plan: Enforce user-service role and ownership checks (DPP-4)

## Brief Description

Enforce role-based access control and resource ownership checks on `user-service` HTTP endpoints. Administrators (`ADMIN`) manage account statuses, register new students and instructors, browse student and instructor directories, and read or update any profile. Students (`STUDENT`) and instructors (`INSTRUCTOR`) can read and update only their own profile via editable-field update requests, while receiving HTTP 403 for administrative routes, directory routes, other users' profiles, and cross-role profile routes. Unauthenticated callers continue to receive HTTP 401.

## Implementation Strategy

1. Require `@RolesAllowed("ADMIN")` on:
   - `UserResource.updateStatus` (`PATCH /api/v1/users/{id}/status`)
   - `StudentResource.register` (`POST /api/v1/students`)
   - `StudentResource.search` (`GET /api/v1/students`)
   - `InstructorResource.register` (`POST /api/v1/instructors`)
   - `InstructorResource.list` (`GET /api/v1/instructors`)
2. Require `@RolesAllowed("ADMIN", "STUDENT")` on `StudentResource.get` (`GET /api/v1/students/{id}`) and `StudentResource.update` (`PUT /api/v1/students/{id}`), and `@RolesAllowed("ADMIN", "INSTRUCTOR")` on `InstructorResource.get` (`GET /api/v1/instructors/{id}`) and `InstructorResource.update` (`PUT /api/v1/instructors/{id}`).
3. Inject `io.quarkus.security.identity.SecurityIdentity` into `StudentResource` and `InstructorResource`. Before calling any lookup or update use case in `get` and `update`, invoke `requireAdminOrOwner(targetId)`:
   - Allow if `ADMIN` is present in `securityIdentity.roles`.
   - Otherwise require the matching owner role (`STUDENT` in `StudentResource`, `INSTRUCTOR` in `InstructorResource`) in `securityIdentity.roles` and parse `(securityIdentity.principal as? JsonWebToken)?.subject` as a UUID equal to `targetId`.
   - Throw `jakarta.ws.rs.ForbiddenException` on any mismatch, non-`JsonWebToken` principal, or non-UUID `sub` claim (passed through as HTTP 403 by `BaseExceptionMapper`). SmallRye JWT rejects tokens missing `sub` at authentication time with HTTP 401.
4. Replace `RegisterStudentRequest` and `RegisterInstructorRequest` on `PUT` profile updates with dedicated editable-field DTOs under `user-service/.../web/dtos/`:
   - `UpdateStudentProfileRequest` (`firstName`, `lastName`, `phone`, `guardianContact`)
   - `UpdateInstructorProfileRequest` (`firstName`, `lastName`, `phone`, `specialties`, `vehicleAssigned`)
   - Keep credentials (`email`, `password`), `role`, `status`, and non-editable profile fields (`dateOfBirth`, `licenseStage`, `licenseCertNumber`, `yearsExperience`) outside profile update payloads. Admin and self-service `PUT` share the same editable DTO.
5. Keep all use cases and core domain classes independent of authentication (zero Quarkus or security imports in `core` or `application`). Fix three existing `user-service` transaction/persistence bugs needed for HTTP mutations against PostgreSQL:
   - Add `jakarta.transaction.Transactional` to `UpdateAccountStatusUseCase.execute`, `RegisterInstructorUseCase.execute`, and `UpdateInstructorProfileUseCase.execute`.
   - Update `PanacheStudentProfileRepository.save` to merge existing entities (matching `PanacheInstructorProfileRepository.save`).
6. Add an ephemeral RSA key `QuarkusTestResourceLifecycleManager` (`JwtTestKeyResource`) using existing `smallrye-jwt-build` and a PostgreSQL fixture helper (`UserServiceTestFixtures`) so `UserResourceTest`, `StudentResourceTest`, and `InstructorResourceTest` test both unit behavior and real HTTP Bearer JWT auth (401, 403, 200, 201, 204) plus verification that rejected mutations leave stored data unchanged.

## Impacted Services

- `user-service`:
  - `web/api`: `UserResource.kt`, `StudentResource.kt`, `InstructorResource.kt`
  - `web/dtos`: new `UpdateStudentProfileRequest.kt`, new `UpdateInstructorProfileRequest.kt`
  - `application/usecase`: `UserUseCases.kt`, `InstructorUseCases.kt` (`@Transactional` only)
  - `infrastructure/repository`: `PanacheStudentProfileRepository.kt` (merge on existing entity)
  - `src/test/.../web/api`: new `JwtTestKeyResource.kt`, new `UserServiceTestFixtures.kt`, extended `UserResourceTest.kt`, `StudentResourceTest.kt`, `InstructorResourceTest.kt`
- No database migrations, no build file changes, no `dpp-commons` changes, and no changes to other services.

## Architecture Justification

- Enforcing `@RolesAllowed` and JWT `sub` ownership checks at the JAX-RS resource boundary keeps `core` and `application` free of security and Quarkus dependencies, preserving Clean Architecture.
- Injecting `io.quarkus.security.identity.SecurityIdentity` avoids a `quarkus-oidc` classpath collision where `OidcJsonWebTokenProducer` returns `NullJsonWebToken` for CDI `@Inject JsonWebToken` when `quarkus.oidc.tenant-enabled=false` and SmallRye JWT authenticates Bearer tokens. Checking `(securityIdentity.principal as? JsonWebToken)?.subject` directly against the path UUID (`id`) avoids ambiguity with `upn` or `Principal.getName()` while matching `SmallRyeTokenIssuer`, which writes `subject(userId.value.toString())` and `groups(setOf(role.name))`.
- Performing `requireAdminOrOwner(id)` before `getStudentUseCase` / `getInstructorUseCase` prevents existence leakage (returning 403 rather than 404 when a non-owner probes an unknown UUID).
- Dedicated `Update*ProfileRequest` DTOs keep credentials, roles, statuses, and non-editable fields out of profile updates without inventing an unrelated API redesign.
- Generating ephemeral RSA keypairs in `JwtTestKeyResource` exercises real SmallRye JWT verification in `@QuarkusTest` without committing secrets or adding new test dependencies.

## Risk Assessment

- Changing `PUT /api/v1/students/{id}` and `PUT /api/v1/instructors/{id}` from `Register*Request` to `Update*ProfileRequest` narrows the accepted fields. Clients omitting `email` and `password` now succeed, and default Jackson configuration ignores extra unknown fields if legacy clients still send them.
- `PanacheInstructorProfileRepositoryTest.returnsEmptyPageWhenNoProfilesExist()` asserts zero rows in `instructor_profiles`. Every HTTP integration test must clean up all seeded and HTTP-created accounts and profiles in `@AfterEach`.
- `InstructorProfileJpaEntity.specialties` is a lazy `@ElementCollection`. HTTP `GET`/`PUT` paths must be verified against real PostgreSQL to confirm no `LazyInitializationException` occurs outside a transaction.
- `UpdateStudentProfileRequest` keeps `guardianContact` nullable to preserve existing behavior while leaving minor guardian-contact validation on updates to separate ticket DPP-25.
- `@RolesAllowed` rejections in Quarkus Security (`io.quarkus.security.ForbiddenException`) must return HTTP 403 rather than hitting `BaseExceptionMapper`'s 500 fallback. Verified via real HTTP tests on `UserResource` and `StudentResource`.
- `dpp.quarkus-service.gradle.kts` includes both `quarkus-smallrye-jwt` and `quarkus-oidc`, so CDI `JsonWebToken` injection produces an empty `NullJsonWebToken` under SmallRye JWT auth. Reading `securityIdentity.roles` and `(securityIdentity.principal as? JsonWebToken)?.subject` from `SecurityIdentity` resolves this cleanly.

## Execution Checklist

- [x] Fetch `origin` and create branch `fix/DPP-4-enforce-user-service-role-checks` from `origin/main`, confirming merge-base matches `origin/main`.
- [x] Create and commit `plans/Plan-Enforce-User-Service-Role-Checks.md`.
- [x] Fix missing `@Transactional` annotations in `UserUseCases.kt` and `InstructorUseCases.kt` and merge behavior in `PanacheStudentProfileRepository.kt`, then run `:user-service:test` and commit.
- [x] Enforce `@RolesAllowed("ADMIN")` on `UserResource.kt`, add `JwtTestKeyResource.kt` and `UserServiceTestFixtures.kt`, extend `UserResourceTest.kt` with HTTP auth/role/persistence checks, and run `UserResourceTest`.
- [x] Add `UpdateStudentProfileRequest.kt`, enforce role/ownership checks on `StudentResource.kt`, extend `StudentResourceTest.kt` with unit and HTTP auth/ownership/persistence checks, and run `StudentResourceTest`.
- [x] Add `UpdateInstructorProfileRequest.kt`, enforce role/ownership checks on `InstructorResource.kt`, extend `InstructorResourceTest.kt` with unit and HTTP auth/ownership/persistence checks, and run `InstructorResourceTest`.
- [x] Run `:user-service:spotlessKotlinApply` and `:user-service:test --rerun-tasks :user-service:spotlessKotlinCheck` with 0 failures and 0 skipped.
- [x] Audit changed files (Clean Architecture imports, no em-dashes/emojis, no secrets or build changes), commit code and plan updates cleanly.
