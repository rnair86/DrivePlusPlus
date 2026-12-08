# Plan: DPP-9 preference outbox

## Brief Description

Make `notification-preference-service` write `preference.updated` events to a transactional outbox in the same database transaction as the preference change, and relay them to RabbitMQ with broker confirmation and retry. Today events are sent after commit and are lost if the broker or process fails at that moment.

## Implementation Strategy

Follow `design/outbox-reuse-decision.md` sections 5 and 6.

- Add `implementation(project(":dpp-outbox"))`.
- Add `V1.2.0__Create_outbox_events.sql` with the fresh-table DDL from section 5.1.
- Remove `RabbitMqEventPublisher` and the `mp.messaging.outgoing.dpp-events-out.*` settings. Keep the incoming `user-events` channel.
- Add `dpp.outbox.*` settings. Relay is disabled by default, including in `local/docker-compose.services.yml`, and enabled for `%dev`. The operator sets `PREFERENCE_OUTBOX_RELAY_ENABLED=true` after the checks in the rollout runbook (changed after review; the first version enabled it in compose).
- Use cases stay unchanged: all publishing ones are already `@Transactional`.
- Tests run in a disposable schema and exchange. `PreferenceOutboxIntegrationTest` replaces `PreferenceEventAtomicityTest`.

## Impacted Services

- `notification-preference-service`: build, migration, config, publisher, tests.
- `preferences` database: new `outbox_events` table.
- `local/`: compose setting and the preference rollout runbook (snapshot now needs an outbox drain).
- `docs/system-design/driving-school-system-design.md`.
- Unchanged: `dpp-outbox`, `dpp-commons`, `notification-service`, event routing key and payload.

## Architecture Justification

The shared module was chosen and approved in DPP-49 and built in DPP-54, so no alternative is reopened here. `core` and `application` code keep using the `DomainEventPublisher` contract.

## Risk Assessment

- Retries and backoff can reorder events. The DPP-28 revision check in `notification-service` rejects stale ones.
- Delivery is at least once, so a duplicate is possible; the same revision check ignores it.
- The API returns before delivery applies the change: normally about 2 seconds, up to about 60 seconds after a broker outage, longer for a large backlog.
- The ADMIN snapshot now fills the outbox and drains at about 50 rows per 2 seconds. Waiting only on queues could pass too early.
- Rolling back to an older image strands pending rows, so the outbox must be drained first.

## Execution Checklist

- [x] Baseline: `:notification-preference-service:test` passes before changes
- [x] Failing outbox integration tests (commit, rollback, broker outage, recovery, contract, stale revision)
- [x] Migration, dependency, configuration, publisher removal
- [x] Existing tests moved to disposable schema and outbox exchange
- [x] Compose setting, runbook and system design docs
- [x] Full test suite, format check and build pass
- [x] Independent review and fixes
- [x] Commit, push, pull request
