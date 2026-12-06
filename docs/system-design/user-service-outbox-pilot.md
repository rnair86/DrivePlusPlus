# user-service transactional outbox pilot (DPP-6)

Scope: `user.student.registered`, `user.instructor.registered`, `user.status.changed`. The sections below describe the DPP-6 pilot and its observed evidence. [DPP-49](../../design/outbox-reuse-decision.md) decided to extract the runtime into an opt-in shared `:dpp-outbox` Gradle module, and DPP-54 did so: the classes now live in `dpp-outbox` and `user-service` consumes them, while `outbox_events` Flyway migrations, AMQP credentials, and use-case transaction boundaries stay service-local. The hardening that DPP-54 added (backoff, cleanup, eligibility, client name, lossless payload) is described in the design note; where it changes a statement below, the statement is marked.

## How it works

- `OutboxEventPublisher` is the only `DomainEventPublisher`. It inserts a row into `outbox_events` in the caller's transaction (`@Transactional(MANDATORY)`, so a call outside a transaction fails). Use cases are unchanged except for the transaction boundary on instructor registration and status change.
- `OutboxRelay.drain()` claims the oldest unpublished row with `FOR UPDATE SKIP LOCKED` inside a transaction, sends it, waits for the broker confirmation, and sets `published_at`. One row per transaction. It stops at the first failure. (DPP-54: a failed row now backs off, so later ticks skip it and deliver newer rows.)
- `RabbitMqOutboxSender` uses the AMQP client directly (`dpp.outbox.rabbitmq.*`), not the SmallRye emitter. It keeps one confirm-mode channel and sends synchronously with a bounded connect and confirm wait. After failure it closes and discards the connection so the next attempt reconnects instead of retaining connector-buffered work. An uncertain send can already have reached the broker and may be duplicated on retry. Messages are persistent (delivery mode 2) with content type `application/json`. Routing key stays the event type, exchange stays `dpp.events`, and the JSON body is the same `Json.encode(envelope)` the connector wrote.
- `OutboxRelayScheduler` calls `drain()` every 2 seconds (`dpp.outbox.relay.interval`), confirm timeout 10 seconds (`dpp.outbox.relay.confirm-timeout`), batch of 50. It uses a plain scheduled executor because `quarkus-scheduler` is not a user-service dependency.
- Logs carry event ID, event type and exception class only. `last_error` holds the exception class name.

## Observed behavior

All observations come from tests in `user-service/src/test/.../infrastructure/outbox` against local PostgreSQL 18 and RabbitMQ 4, unless noted.

| Behavior | Observed |
|---|---|
| Commit and rollback, all three flows | Commit leaves one business change and one outbox row. A rollback after the use case call leaves neither. Calling the publisher outside a transaction fails (`TransactionalException` caused by `TransactionRequiredException`). |
| Broker confirmation and contract | The relayed message matches the JSON the previous direct publisher produced for the same envelope (compared as JSON objects). Routing key equals the event type, `eventId` equals the stored ID. |
| Broker unavailable | A TCP proxy in front of RabbitMQ was stopped. Each tick failed at once with `ConnectException`. The row stayed pending, `attempts` incremented, `last_error` was `ConnectException`. A sender created while the broker was down failed in under 5 seconds and later succeeded without a restart. |
| Recovery | After the proxy returned, the next tick delivered the row once, persistent, with the original event ID and full contract. A freshly constructed relay and sender behaved the same within the existing test process; a process restart was not exercised. No stale copy arrived before the retry (3 second watch). |
| Duplicates after an outage | None observed. The earlier emitter delivered one extra copy per abandoned attempt (2 copies after 2 attempts, 3 after 3). The direct sender buffers nothing. |
| Lost callback | With the earlier emitter, a connection drop left the in-flight send without an ack or nack for 60+ seconds, and a failed first connection was cached for good (connector source, SmallRye 4.36.0). The direct sender recovers from failed initial connections and had no stale copies in the tested proxy-stop-between-ticks scenario. A real in-flight TCP drop was not exercised; this does not prove every failure mode is eliminated. |
| Interrupted confirmation | A recording sender simulated success, then an injected failure prevented the transaction from marking the row published. This was not a real broker confirmation followed by a database failure. The row stayed pending and the next drain sent an identical envelope (same event ID, timestamp, payload). |
| Concurrent relays | 4 relays draining 40 rows sent each row exactly once and never had one row in flight twice. An uncommitted pilot experiment removing `FOR UPDATE SKIP LOCKED` reported 160 sends for 40 rows; the committed test covers the locked case. |
| Replay at the consumer | A real relayed `user.student.registered` message was fed to `notification-preference-service`'s listener twice with an opt-out and quiet hours saved between the two deliveries (one-off check, not committed). Seven default rows, opt-out and quiet hours were unchanged. This is the DPP-7 behavior. |
| Log content | A capturing log handler saw the event ID and no email, name or exception message text. |

## Information for the DPP-49 sharing decision

The table, `OutboxRepository`, `OutboxRelay`, `OutboxRelayScheduler`, `OutboxSender`, and the `DomainEventPublisher` implementation are candidates for reuse. Each adopting service needs its own Flyway migration, AMQP configuration, and use-case transaction boundaries.

Open points the pilot did not solve:

- The SmallRye emitter was not usable for a relay: it never recovers from a failed first connection and delivers abandoned sends late. The direct AMQP sender fixes both but makes the sender code service-local. A shared component should keep this design. Duplicates are still possible when the confirm arrives but the commit fails, so consumers must be idempotent. A per-row backoff would reduce reconnect attempts during a long outage.
- The relay stops at the first failure, so one permanently failing row delays all later rows. (Addressed in DPP-54 by per-row backoff.)
- The pilot selects by insert ID within one relay; concurrent relays can reorder delivery. Proposed backoff also allows reordering within one replica. The current notification preference cache overwrites on arrival: an old enable can undo a newer opt-out. DPP-9 rollout requires DPP-28 revision checks. DPP-7 registration seeding replay does not cover this path.
- A broker confirm does not prove a queue received the message (no mandatory flag, so an unroutable message is still confirmed). `user.#` and the preference queue bindings exist today.
- Published rows are never deleted. A retention job is needed. (Addressed in DPP-54 by bounded retention cleanup.)
- The relay holds one database connection across synchronous setup, publish, confirmation and retirement. The confirm timeout is not a total I/O deadline: the sender completes those operations before returning its future, and socket back pressure may stall publication.
- `occurredAt` is truncated to microseconds when recorded, because PostgreSQL `timestamptz` stores microseconds. The stored and sent values are equal.
- Tests do not touch shared data. Every `@QuarkusTest` runs in a disposable PostgreSQL schema, and the broker test publishes to a disposable exchange. Shared `identity` row counts and queue depths were identical before and after a full `:user-service:test`.
- Not covered: an operating-system process restart, a broker drop during an in-flight publish, or stalled socket writes. The proxy outage occurs between ticks. Do not infer an end-to-end publish deadline from the confirm timeout.
