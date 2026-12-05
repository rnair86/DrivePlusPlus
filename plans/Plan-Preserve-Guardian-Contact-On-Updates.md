# Plan: Preserve Guardian Contact On Updates (DPP-25)

## Brief Description

Enforce the same minor guardian-contact validation used at student registration on every profile update path (admin and self-service). Validate the resulting profile using its stored date of birth before persistence; reject missing, empty, or whitespace-only contacts for minors without mutating stored data.

## Implementation Strategy

1. Extract guardian-contact validation into `StudentProfile` in core (framework-free), centralizing `isMinor()` plus `guardianContact.isNullOrBlank()` and throwing `MinorMissingGuardianContactException`.
2. Call the shared validation from `RegisterStudentUseCase` (preserve behavior) and `UpdateStudentProfileUseCase` before `repo.save`.
3. Leave `StudentResource` merge logic unchanged; validation runs in the use case after the resource builds the resulting profile.
4. Add unit tests in `StudentUseCasesTest` for update success/failure cases (minor with contact, minor without, whitespace, legacy minor, adult without contact, no save on rejection).
5. Add integration tests in `StudentResourceTest` for admin and student update paths returning 422 and leaving DB unchanged.

## Impacted Services

- `user-service` — `StudentProfile.kt`, `StudentUseCases.kt`, tests only (`StudentResource.kt` unchanged unless wiring requires it).

## Architecture Justification

Shared validation on the domain model keeps core/application free of duplicated rules and matches registration semantics. Validating in `UpdateStudentProfileUseCase` ensures all callers (REST today, future consumers) get the rule without web-layer duplication.

## Risk Assessment

- Legacy minors with null contact cannot update until they provide contact (intended).
- `dateOfBirth` is not updatable via API; minority is evaluated on stored DOB only (correct per ticket).
- Whitespace-only strings must be treated as blank (`isNullOrBlank()`).
- Registration tests must remain green.

## Execution Checklist

- [x] Create plan file (this document)
- [x] Add `StudentProfile.requireGuardianContactWhenMinor()` (or equivalent)
- [x] Wire validation in `RegisterStudentUseCase` and `UpdateStudentProfileUseCase`
- [x] Extend `StudentUseCasesTest` for update validation scenarios
- [x] Extend `StudentResourceTest` for HTTP 422 and unchanged persistence
- [x] Run `:user-service:test` and `:user-service:spotlessCheck`
- [x] Run `git diff --check`
- [x] Commit on feature branch
## Pull request preparation

- [x] Integrate current main, including the outbox migrations and disposable test schemas.
- [x] Rerun User Service tests and Spotless on the combined branch. All 129 tests passed.
- [x] Verify the diff and push the branch for review.
