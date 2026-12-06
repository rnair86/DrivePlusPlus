# Preference revision rollout (DPP-28)

Order matters. Existing opt-outs stay in effect throughout.

1. Deploy `notification-service`. Flyway V3.0.0 adds `preference_cache.revision` (default 0). Existing cache rows, including opt-outs, keep their value as revision 0. Legacy events still apply to revision-0 rows.
2. Deploy `notification-preference-service`. Flyway V1.1.0 adds `notification_preferences.revision` (default 1 for existing rows). New events carry `revision`.
3. Bootstrap the cache from the authoritative records. Call once with an ADMIN token (repeat is harmless, consumers ignore revisions they hold):

   ```powershell
   curl.exe -X POST -H "Authorization: Bearer $env:ADMIN_TOKEN" http://localhost:8085/api/v1/preferences/snapshot
   # {"published":N}
   ```

4. Verify, per service database (no cross-service access: run each query against its own database):

   ```sql
   -- preferences db: opt-outs and their revisions
   SELECT user_id, event_type, channel, revision FROM notification_preferences WHERE enabled = false;
   -- notification db: same keys must show enabled = false and revision >= 1
   SELECT user_id, event_type, channel, revision FROM preference_cache WHERE enabled = false;
   -- notification db: nothing should remain at revision 0 for a key that exists in preferences
   SELECT count(*) FROM preference_cache WHERE revision = 0;
   ```

5. Only then may DPP-9 enable outbox retries or backoff. Deliver an older enable after a newer opt-out and confirm the cached preference stays disabled.

Rollback: the new columns are additive; older code ignores them.
