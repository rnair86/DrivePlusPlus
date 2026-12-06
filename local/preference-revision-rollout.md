# Preference revision rollout (DPP-28)

This is a maintenance cutover, not a rolling deploy. Old and new versions must never run together against live preference changes.

**Database compatibility is not runtime compatibility.** The new columns are additive and old code still starts against them (`revision` has defaults). But an old producer changes state without advancing the revision, and a revisioned consumer ignores an event at a revision it already holds. A mixed deployment can therefore lose an opt-out. Legacy events (no revision) are also accepted by a revision-0 cache row, so they can flip a value before the bootstrap.

Shell variables used below: `$PG` is `docker exec dpp_postgres psql -U postgres -At`, `$RMQ` is `docker exec dpp_rabbitmq rabbitmqctl`.

## Cutover

1. **Pause.** Block user preference changes (stop the gateway route or the gateway) and stop every event producer so no event is published during the window:
   `docker compose -f local/docker-compose.services.yml stop user-service course-service appointment-service test-service payment-service notification-preference-service`
   Notification delivery is paused by the same step: with producers stopped, no domain event reaches `notification-service`.
2. **Drain the old pipeline.** With the old `notification-service` still running, wait until every queue is empty (ready and unacknowledged both 0):
   `$RMQ list_queues name messages_ready messages_unacknowledged`
   Check `preferences.q.user-events` and all `notif.q.*` queues, including `notif.q.preference-updates`. A non-zero queue means old-format events are still in flight: wait, do not continue.
3. **Stop the old consumer:** `docker compose -f local/docker-compose.services.yml stop notification-service`.
4. **Deploy and start** the new `notification-service` (Flyway V3.0.0) and then the new `notification-preference-service` (Flyway V1.1.0). Leave the other producers and the gateway stopped. Preference mutations stay blocked.
5. **Bootstrap.** Call the snapshot directly on the service port. The path is not routed by the gateway. It needs an ADMIN token:
   ```powershell
   curl.exe -X POST -H "Authorization: Bearer $env:ADMIN_TOKEN" http://localhost:8085/api/v1/preferences/snapshot
   ```
   The returned `{"published":N}` only proves the events were submitted. Wait for `notif.q.preference-updates` to reach 0 ready and 0 unacknowledged, then verify.
6. **Verify exact keys, revisions and state.** Run each query against its own database (no cross-service access) and compare the output byte for byte:
   ```sql
   -- preferences db
   SELECT count(*), md5(string_agg(user_id || '|' || event_type || '|' || channel || '|' || enabled || '|' || revision, ',' ORDER BY user_id, event_type, channel)) FROM notification_preferences;
   -- notification db
   SELECT count(*), md5(string_agg(user_id || '|' || event_type || '|' || channel || '|' || enabled || '|' || revision, ',' ORDER BY user_id, event_type, channel)) FROM preference_cache;
   ```
   Counts and hashes must be equal. On a mismatch, do not resume: inspect the differing keys with the same query without the hash, fix the cause, and repeat step 5 (the snapshot is idempotent).
7. **Resume** the gateway and the other producers.

## Coordinated rollback

Rollback is another maintenance window, for both services together, in this order:

1. Pause as in step 1 and drain as in step 2 (the new consumer drains `notif.q.preference-updates`).
2. Stop both services and deploy the previous version of both. Do not drop columns and do not reset any revision column: a reset would let any old or replayed revisioned event overwrite current state.
3. Old consumer and old producer ignore the extra columns. The cache already equals the producer state (verified by the step 6 query, on `enabled` only). Re-run that query without the `revision` term and compare.
4. Resume.

## Roll forward again after a rollback window

While the old producer ran, state changed without revision changes, so the stored revisions are stale compared with the state. Before deploying the new version again, in a pause and drain window, advance every revision once (monotonic, so nothing that was already sent can outrank it), then bootstrap and verify as in steps 5 and 6:

```sql
-- preferences db, only inside the maintenance window
UPDATE notification_preferences SET revision = revision + 1;
```

Never lower a revision. Old events replayed after a lowered revision would be accepted.

## Remaining limits

- Events are sent after the write commits, but the send is not durable: if the broker or the process fails right after commit the event is lost. Later writes carry a higher revision and the snapshot repairs the cache. Durable delivery is DPP-9.
- Quiet hours are not part of the revisioned event (DPP-26 / DPP-47).
