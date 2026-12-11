# Plan: DPP-59 pull-request CI for contracts and dependents

## Brief Description

Make the pull-request `changes` job test services that depend on a changed service, and test both sides of `contracts/` when a fixture changes. DPP-57 removed the course-service test dependency, so this is the check that keeps a fixture change from landing with only one side run.

## Implementation Strategy

1. In `.github/workflows/ci.yml`, record why each service was selected: `changed`, `dependent`, or `contract`.
2. Keep the existing `run_all` and infrastructure triggers. A service-directory change still selects that service.
3. A `contracts/*` path selects every module whose `build.gradle.kts` contains `dir("contracts")`. Today that is course-service and notification-service.
4. After the path loop, keep adding modules whose `build.gradle.kts` contains `project(":<selected>")` until the set stops growing.
5. Print `service (reason)` in the job log. The `services` output stays a sorted space-separated list so the build and test jobs are unchanged.
6. Prove the four acceptance cases by running the filter against synthetic path lists. The dependent case uses a scratch copy of a build file that declares `project(":course-service")`. Run `actionlint` on the workflow.

## Impacted Services

- `.github/workflows/ci.yml` only. No service code, Gradle tasks, or Compose files.

## Architecture Justification

The filter follows the real Gradle edges: `project(":...")` for dependents and `dir("contracts")` for fixture consumers, the form DPP-57 added. Selecting every service for any `contracts/` change would rebuild modules that do not read the fixtures. DPP-59 leaves `run_all` for shared modules such as `dpp-commons` and `dpp-outbox`.

## Risk Assessment

- A comment that contains `project(":course-service")` would select that module. The same string is what Gradle uses, and the ticket asks for that grep.
- `services` must stay a sorted unique list. Reasons are log-only, so the build and test jobs keep their current `for svc in $SERVICES` loops.
- An empty selection must still leave `services` empty for a Markdown-only pull request.

## Execution Checklist

- [x] Update the `changes` filter and print the selection reason
- [x] Run the four synthetic path cases, including a scratch `project(":course-service")` dependency
- [x] Run actionlint on `ci.yml`
- [x] Cross-family review. `changed` now overrides `contract` when one pull request edits both a fixture and that service.
- [x] Open the pull request
