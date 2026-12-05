# user-service transactional outbox pilot (DPP-6)

Scope: `user.student.registered`, `user.instructor.registered`, `user.status.changed`. Nothing is shared yet. DPP-49 decides whether and how to extract.

## How it works

- `OutboxEventPublisher` is the only `DomainEventPublisher`. It inserts a row into `outbox_events` in the caller's transaction (`@Transactional(MANDATORY)`, so a call outside a transaction fails). Use cases are unchanged except for the transaction boundary on instructor registration and status change.
- `OutboxRelay.drain()` claims the oldest unpublished row with `FOR UPDATE SKIP LOCKED` inside a short transaction, sends it, waits for the broker confirmation, and sets `published_at`. One row per transaction. It stops at the first failure.
- The channel uses `publish-confirms=true`, so the ack that completes the send future is the broker's publisher confirm. Routing key stays the event type, exchange stays `dpp.events`, and the envelope is unchanged.
- `OutboxRelayScheduler` calls `drain()` every 2 seconds (`dpp.outbox.relay.interval`), confirm timeout 10 seconds (`dpp.outbox.relay.confirm-timeout`), batch of 50. It uses a plain scheduled executor because `quarkus-scheduler` is not a user-service dependency.
- Logs carry event ID, event type and exception class only. `last_error` holds the exception class name.

## Observed behavior

All observations come from tests in `user-service/src/test/.../infrastructure/outbox` against local PostgreSQL 18 and RabbitMQ 4, unless noted.

| Behavior | Observed |
|---|---|
| Commit and rollback, all three flows | Commit leaves one business change and one outbox row. A rollback after the use case call leaves neither. Calling the publisher outside a transaction fails (`TransactionalException` caused by `TransactionRequiredException`). |
| Broker confirmation and contract | The relayed message matches the JSON the previous direct publisher produced for the same envelope (compared as JSON objects). Routing key equals the event type, `eventId` equals the stored ID. |
| Broker unavailable | A TCP proxy in front of RabbitMQ was stopped. Each tick ended with `TimeoutException` after the confirm timeout. The row stayed pending, `attempts` incremented, `last_error` was `TimeoutException`. |
| Recovery | After the proxy returned, the next tick delivered the row and set `published_at`. With the same relay and with a freshly constructed relay (no memory of earlier sends) the delivered message carried the original event ID. |
| Duplicates after an outage | The broker received one copy per abandoned attempt: 2 copies after 2 attempts and 3 copies after 3 attempts, in two runs. All copies had the original event ID. |
| Lost callback | When the connection dropped with a send in flight, the connector logged `Failed to publish message: Not connected` and never acked or nacked that message, even 60 seconds after reconnect. A relay that waited on that send would not have finished within the observation window, so the relay abandons a timed-out send and sends again. |
| Interrupted confirmation | The sender confirmed, then the transaction that marks the row published failed. The row stayed pending and the next drain sent an identical envelope (same event ID, timestamp, payload). |
| Concurrent relays | 4 relays draining 40 rows sent each row exactly once and never had one row in flight twice. With `FOR UPDATE SKIP LOCKED` removed, the same test produced 160 sends for 40 rows. |
| Replay at the consumer | A real relayed `user.student.registered` message was fed to `notification-preference-service`'s listener twice with an opt-out and quiet hours saved between the two deliveries (one-off check, not committed). Seven default rows, opt-out and quiet hours were unchanged. This is the DPP-7 behavior. |
| Log content | A capturing log handler saw the event ID and no email, name or exception message text. |

## Information for the DPP-49 sharing decision

Generic as written: the table, `OutboxRepository` (native SQL), `OutboxRelay`, `OutboxRelayScheduler`, `OutboxSender`, and the `DomainEventPublisher` implementation. The service-specific parts are the Flyway migration, the channel name inside `RabbitMqOutboxSender`, and the transaction boundaries in the use cases.

Open points the pilot did not solve:

- Duplicates grow with outage length. Each failed tick leaves a message in the connector that may be delivered after recovery. At 2 second interval plus 10 second timeout that is about 300 attempts an hour for the head row. Consumers must be idempotent, and a per-row backoff or a sender with a hard timeout would remove most of it.
- The relay stops at the first failure, so one permanently failing row delays all later rows.
- Ordering is by insert ID within one relay. Concurrent relays can deliver out of order. No current consumer depends on ordering.
- A broker confirm does not prove a queue received the message (no mandatory flag, so an unroutable message is still confirmed). `user.#` and the preference queue bindings exist today.
- Published rows are never deleted. A retention job is needed.
- The relay holds one database connection for up to the confirm timeout per tick during an outage.
- `occurredAt` is truncated to microseconds when recorded, because PostgreSQL `timestamptz` stores microseconds. The stored and sent values are equal.
- The tests send real messages to `dpp.events` on the local broker. They land in the durable `notif.q.user-events` and `preferences.q.user-events` queues when no consumer is running.
