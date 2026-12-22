# Evidence — DPP-82 (scheduled cleanup for expired refresh tokens)

### Run 2026-12-21T23:00:00Z
- Revision: `b55b608471be0e0bbf01942a44398434c862d98b` (branch `feat/DPP-82-refresh-token-cleanup`; untracked: `plans/Plan-DPP-82-Refresh-Token-Cleanup.md`, `contracts/openapi/user-service.json` regen noise). Earlier runs at `64de889`/`133704c`/`ff1f885`; only test additions and review-fix guards since, no prod-behavior change after the live purge run.
- Environment: local (user-service container `dpp_local_services-user-service-1`, PostgreSQL `dpp_postgres`, Quarkus prod profile)
- Execution: automated `@QuarkusTest` suites + live container startup/migration check + live purge via temporary 30s interval override
- Artifacts: `C:\Users\rohit\AppData\Local\Temp\proof\DPP-82\2026-12-21T230000Z\`

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | Expired rows across ACTIVE/SUSPENDED/ARCHIVED users purged; unexpired plain/replaced/revoked rows kept | All `expires_at <= now` deleted, all `expires_at > now` kept | 6 expired deleted, 5 unexpired kept; a row locked by a concurrent transaction is skipped by one purge and deleted by the next | `RefreshTokenCleanupTest.xml` (7 tests, Run 2026-12-21T23:00:00Z) | pass |
| AC2 | More expired rows than `batchSize` | All deleted across bounded transactions; total count returned | 6 rows with batch size 2 → returned 6 | `RefreshTokenCleanupTest.xml` (Run 2026-12-21T23:00:00Z) | pass |
| AC3 | `...cleanup.enabled=false` at startup | No scheduler thread starts | Expired row still present after 300ms at 50ms interval | `RefreshTokenCleanupTest.xml` (Run 2026-12-21T23:00:00Z) | pass |
| AC4 | Transient failure during a tick | Scheduler keeps running, later tick purges | 2 failing ticks then purge; `calls >= 3`, row gone | `RefreshTokenCleanupTest.xml` (Run 2026-12-21T23:00:00Z) | pass |
| Migration | Fresh container start applies V1.4.0; index `idx_refresh_tokens_expires_at` exists | Flyway migrated 1.3.0 → 1.4.0 on first start; `\d refresh_tokens` + `pg_indexes` show the index live | `container-startup.log` section A, `index-proof.log` (Run 2026-12-21T23:00:00Z) | pass |
| Live purge | Synthetic expired/unexpired rows + 30s interval override | Log reports removal; expired gone, unexpired kept | `refresh-token-cleanup` thread removed 4 expired rows; post-purge SELECT shows only the 3 unexpired (plain/replaced/revoked); synthetic rows + users deleted afterwards, count 0 | `container-startup.log` section B, `seed.sql`, `live-purge-select.log` (Run 2026-12-21T23:00:00Z) | pass |

Verification: Verified
Passed: 6 | Failed: 0 | Not run: 0
