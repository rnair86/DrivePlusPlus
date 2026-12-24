# DPP-91 evidence

### Run 2026-12-24
- Revision: `6781e43` (clean; images built from cc1a989 content, later commit changes one test file only)
- Environment: local docker compose behind Traefik (http://localhost:8000), signed in as the local admin
- Execution: `probe.sh` before (images without the change) and after (rebuilt course-service and user-service); `gradlew :dpp-commons:test :course-service:test :user-service:test` and `spotlessCheck`; `pnpm lint typecheck test build` in frontend
- Artifacts: before/probe.log, after/probe.log, after/tests.log, probe.sh

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | No parameters, all four lists | 200, page 0, size 20 | 200, page 0, size 20 | after/probe.log | pass |
| AC2 | size=101, size=0, page=-1, all four lists | 422 urn:dpp:invalid-page-request | 422 with that type, 12 of 12 (before: 200 or 500) | before/probe.log, after/probe.log | pass |
| AC3 | size=100, all four lists | 200 | 200, size 100 | after/probe.log | pass |
| Extra | Anonymous call with size=101 | 401, not 422 | 401 | after/probe.log | pass |

Test results (after/tests.log): dpp-commons 6/6, course-service 97/97, user-service 221/221, spotlessCheck clean, frontend lint/typecheck/test/build pass.

Out of scope, observed: page=2147483647&size=100 returns 500 (IllegalArgumentException: First result cannot be negative, from int overflow of page * size). See the last lines of after/probe.log.
