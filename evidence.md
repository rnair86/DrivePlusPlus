# DPP-74 verification

### Run 2026-12-23T22:07:00Z
- Revision: `41104861f656d0ef1c87d021f189ce9ed9c6da03` plus uncommitted change (staged diff SHA-256 48b6951820dc289b), committed unchanged right after this run
- Environment: isolated test. Freshly built dpp/payment-service image on :18084 with an empty PostgreSQL 18 container and a throwaway JWT key. Incoming enrollment channel disabled.
- Execution: `./gradlew :payment-service:quarkusBuild -x test`; `docker compose -f local/docker-compose.services.yml up -d --build --no-deps payment-service` (started, schema 1.0.11); `python proof.py <key> requests.log`; `./gradlew :payment-service:test :payment-service:spotlessCheck` (96 tests, 0 failures)
- Artifacts: run1/requests.log, run1/startup.log, run1/schema.log, proof.py

Verification: Verified. Passed: 8 | Failed: 0 | Not run: 0 (17 assertions in the script)

| Criterion | Scenario | Expected | Observed | Evidence | Status |
|---|---|---|---|---|---|
| AC1 | 250.00 invoice, 100.00 paid, list | amountPaid 100, balance 150 | As expected | run1/requests.log | pass |
| AC2 | Same key twice | First payment both times, one row, one event | As expected | run1/requests.log | pass |
| AC3 | Key reused with other amount, method, invoice | 409 idempotency-conflict | 409 for all three, nothing stored | run1/requests.log | pass |
| AC4 | No header | Recorded normally | 201 twice, two rows | run1/requests.log | pass |
| AC5 | Overpaid, paid, cancelled | 422 / 409 with urn types | As expected | run1/requests.log | pass |
| Edge | 12 concurrent retries of one key | One payment | 12 x 201, one id, one row | run1/requests.log | pass |
| Edge | One key raced across 12 invoices | One payment, rest 409 | 1 x 201, 11 x 409, one row | run1/requests.log | pass |
| Migration | Start on empty database | V1.0.11 applied, partial unique index | As expected | run1/startup.log, run1/schema.log | pass |

### Run 2 (after review fixes)
- Revision: `378091ecdf5e19e39703f0811a1e5962bfae3147` (clean)
- Environment: same as run 1, image rebuilt from this revision; local payment-service container recreated from it
- Execution: `quarkusBuild -x test`, `docker compose ... up -d --build --no-deps payment-service`, `python proof.py`; `:payment-service:test spotlessCheck` passed at 15a45f4 (later commit is documentation only)
- Artifacts: run2/requests.log, run2/startup.log, run2/schema.log
- Result: all scenarios in the table above rerun and passed (17 assertions, 0 failed). These rows supersede the run1 artifacts.

### Run 3 (current; supersedes runs 1 and 2)
- Revision: `5cb6dbf47cd18c8349a9978af4eae4bd2e06cbab` (clean)
- Execution: `gradlew :payment-service:test --rerun :payment-service:spotlessCheck :payment-service:quarkusBuild`; `docker compose -f local/docker-compose.services.yml up -d --build --no-deps payment-service`; `python proof.py` against the isolated instance
- Artifacts: run3/gradle.log, run3/compose.log, run3/startup.log, run3/schema.log, run3/requests.log
- Result: every scenario in the table above rerun and passed (17 assertions, 0 failed)

### Run 4 (current; supersedes runs 1 to 3)
- Revision: `555e96c79d045189116f0cc1e766ac399eefae7d` (clean)
- Execution: same steps as run 3; adds migration V1.0.12, and schema.log shows the index is usable by the planner
- Artifacts: run4/gradle.log, run4/compose.log, run4/startup.log, run4/schema.log, run4/requests.log
- Result: every scenario in the table above rerun and passed (17 assertions, 0 failed)
