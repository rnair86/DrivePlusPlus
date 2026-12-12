# Plan DPP-47: Propagate quiet hours and the school time zone to notification delivery

Branch: `fix/DPP-47-quiet-hours-propagation` in `.worktrees/DPP-47-quiet-hours-propagation`, from `origin/main` (`f63b3c2`).
Ticket type: Bug. Story points: 3. This ticket is implemented first, as its own PR, because DPP-26
assumes its delivery cache exists and the user chose this sequencing. DPP-26 keeps its confirmed
TDD seams and relevance scope in `plans/Plan-DPP-26-Quiet-Hours-Deferral.md` in its own worktree.

## Brief Description

Saved quiet hours never reach notification-service: the `preference.updated` payload in
notification-preference-service and the `preference_cache` table / consumer payload in
notification-service carry only `enabled` and `revision`, and notification-service has no school
time zone configuration. This change sends and persists nullable quiet-hours start/end on both
sides, distinguishes a legacy event (fields absent, keep cached quiet hours) from an explicit
clearing (fields present and null, clear the cache), and validates one IANA school zone from
deployment configuration in notification-service, reusing the appointment-service pattern.

Acceptance criteria from DPP-47:

- A saved window reaches the delivery cache with both endpoints and a valid configured school zone.
- Existing saved windows are available without users editing them again.
- Older messages remain readable and cannot clear newer known settings. An explicit clearing is
  reflected in the cache.

## Implementation Strategy

Findings from code reading on `origin/main`:

- Producer: `PreferenceUseCases.kt` `toPayload()` builds `PreferenceUpdatedPayload(userId,
  eventType, channel, enabled, revision)` from the saved `NotificationPreference`, which already
  carries `quietHoursStart`/`quietHoursEnd` (stored columns exist since V1.0.0). Toggle returns the
  stored row including quiet hours; `PublishPreferenceSnapshotUseCase` republishes every stored row
  with its revision, so adding the fields to the payload automatically backfills existing windows.
- Consumer: `PreferenceCacheEntry`, `PreferenceCacheJpaEntity`, the conditional upsert SQL in
  `PanacheNotificationRepositories.kt`, and `PreferenceUpdatedListener` carry no quiet hours. The
  upsert already implements DPP-28 revision ordering in one conditional statement; the quiet-hours
  change must compose with it, not replace it.
- Absent vs explicit-null cannot be told apart after Jackson mapping to a Kotlin data class
  (both become null). The listener receives a Vert.x `JsonObject`, so field presence is computed
  there (`payload.containsKey(...)`) and carried into the payload as `quietHoursSpecified`.
- appointment-service already has the school-zone pattern: `school.time-zone=${SCHOOL_TIME_ZONE}`
  with no default, `%test.school.time-zone=America/New_York`, and an eager
  `SchoolTimeZoneProducer` that fails startup on an invalid zone. Local compose sets
  `SCHOOL_TIME_ZONE: ${SCHOOL_TIME_ZONE:-America/New_York}` for appointment-service only.

Planned seams (TDD):

1. Producer payload (unit, `PreferenceUseCasesTest`): upsert and snapshot publish payloads whose
   quiet-hours fields equal the saved window; toggle keeps the saved window in its payload.
2. Consumer listener (unit/JSON, `PreferenceUpdatedEnvelopeJsonTest` and
   `NotificationListenerTest`): legacy JSON without quiet fields forwards `specified=false`;
   explicit nulls forward `specified=true` with nulls; present values forward both times. Malformed
   `LocalTime` strings follow the existing unknown-name behaviour path only if mapping fails
   before the listener; payloads from the real producer are always well-formed.
3. Cache repository (`PanacheNotificationRepositoriesTest`, Postgres): a specified window is
   stored and read back; an unspecified (legacy) upsert changes `enabled`/`revision` but leaves
   stored quiet hours intact; a specified explicit clear nulls them; an older revision cannot
   overwrite a newer window; a legacy insert creates null quiet hours.
4. Use-case/cache read seam: `PreferenceCacheRepository.find(...)` returns the stored entry
   (quiet hours included) so DPP-26 can read the window without raw SQL. `isEnabled` is unchanged.

Steps:

1. Producer first (red-green): add nullable `quietHoursStart`/`quietHoursEnd` (`LocalTime`) to the
   preference-service `PreferenceUpdatedPayload`; `toPayload()` passes the saved values.
2. Consumer model: add the same fields plus `quietHoursSpecified` (default false) to
   `PreferenceCacheEntry` and to the consumer `PreferenceUpdatedPayload`; thread through
   `UpdatePreferenceCacheUseCase.execute(...)` and `PreferenceUpdatedListener` (JsonObject entry
   point computes presence and copies it onto the payload).
3. Persistence: migration `V6.0.0__Add_quiet_hours_to_preference_cache.sql` adds nullable
   `quiet_hours_start TIME` / `quiet_hours_end TIME`; entity fields; upsert SQL gains a specified
   branch (writes both columns on insert and on conflict-update, inside the existing revision
   `WHERE` clause) and keeps the current SQL for the unspecified branch (columns untouched).
   Bind times as strings, mirroring notification-preference-service.
4. `find(...)` on `PreferenceCacheRepository` + Panache implementation via the existing entity;
   update the in-memory fake in `NotificationUseCasesTest`.
5. School zone: copy `SchoolTimeZoneProducer` into notification-service
   (`infrastructure/config`), add `school.time-zone=${SCHOOL_TIME_ZONE}` and the `%test` value to
   `application.properties`, and add the same compose env passthrough appointment-service uses
   to the notification-service entry in `local/docker-compose.services.yml`.
6. Docs: note the payload/cache change in the system design doc if it describes preference events.

## Impacted Services

- `notification-preference-service`: `PreferenceUpdatedPayload` and `toPayload()` only. No schema,
  API, or repository change (quiet hours are already stored and returned by upsert/toggle/snapshot).
- `notification-service`: core `PreferenceCacheEntry`, `PreferenceCacheRepository.find`,
  `UpdatePreferenceCacheUseCase`, `PreferenceUpdatedListener` payload, `PreferenceCacheJpaEntity`,
  Panache upsert SQL, migration V6.0.0, new `SchoolTimeZoneProducer`, `application.properties`,
  `local/docker-compose.services.yml` (notification-service env). No new dependencies.
- Wire compatibility: old consumer ignores the new fields; new consumer treats absent fields as
  legacy keep. No other consumer of `preference.updated` exists.
- Database: notification-service Postgres only, two nullable columns. Existing rows keep working
  (NULL = no quiet hours) until a revisioned event or snapshot republish fills them.

## Architecture Justification

- Presence is detected at the JSON boundary (Vert.x `JsonObject`) instead of a sentinel value:
  explicit clearing is a legitimate, revisioned producer state (user removes quiet hours), so it
  must not be conflated with an old producer that simply never sent the fields. The consumer
  payload carries `quietHoursSpecified` so the use-case and repository seams stay explicit and
  unit-testable without JSON plumbing.
- Two upsert statements (specified / unspecified) instead of one dynamic SQL: each stays a single
  conditional statement decided in the database, preserving the DPP-28 concurrency property
  (duplicate, out-of-order, and concurrent deliveries leave the highest revision) with no
  read-modify-write race.
- The school-zone producer is copied from appointment-service rather than a shared commons bean:
  that is the existing repo pattern for this exact config, and moving it to commons is unrelated
  churn for this ticket.
- `find(...)` is added to the cache repository now because DPP-26 reads the window through the
  same seam; keeping `isEnabled` preserves every existing caller and test.

## Risk Assessment

- Jackson `LocalTime` format: Quarkus registers JavaTimeModule, so the producer serializes
  `"22:00:00"` and the consumer `JsonObject.mapTo` parses it. The JSON seam tests pin this format
  on the consumer side; producer payload object tests pin the values before serialization.
- Null serialization: SmallRye/Quarkus default Jackson includes null fields, which the explicit
  clear depends on (an omitted null would read as legacy). If a future config enabled
  `NON_NULL` inclusion, clears would silently become keeps; the JSON test with explicit nulls
  guards today's behaviour.
- Rollout window: a new producer clearing quiet hours sends revision >= 1; an old producer still
  sending revision 0 cannot clear a revisioned cache row at all (existing rule), and a legacy
  revision-0 cache row can only be cleared by a specified event, which is correct.
- Snapshot backfill relies on operators running the existing snapshot endpoint; code change alone
  does not republish. The PR proof must show a snapshot payload carrying the fields. Existing
  windows become available without user edits once the snapshot runs, per acceptance wording.
- Flyway V6.0.0 applies to the shared local Postgres via tests and at service start. The
  notification-service image must be rebuilt and its container recreated in the same session
  before local startup is called done (AGENTS.md). Never edit V6.0.0 after applying.
- A required `SCHOOL_TIME_ZONE` env var with no default will fail notification-service startup
  anywhere it is not set (same behaviour as appointment-service today). Compose passthrough covers
  local; other deployments must set it. This fail-fast is intentional per DPP-47 step 1.

## Execution Checklist

- [x] Confirm DPP-47-first sequencing, TDD seams, and (for DPP-26 later) relevance scope with user
- [x] Red: producer payload carries quiet hours on upsert, toggle, and snapshot (`PreferenceUseCasesTest`)
- [x] Green: producer payload fields + `toPayload()`; producer tests pass
- [x] Red: consumer JSON/listener forwards legacy vs explicit-null vs present quiet hours
- [x] Green: consumer payload fields, `quietHoursSpecified` presence detection, use-case threading
- [x] Red: repository stores window, legacy keeps it, explicit clear nulls it, older revision loses
- [x] Green: migration V6.0.0, entity, specified/unspecified upsert SQL, `find(...)` seam + fake update
- [x] Green: `SchoolTimeZoneProducer`, `school.time-zone` config, compose env passthrough
- [x] Run `:notification-preference-service:test` and `:notification-service:test` (unit slices first, then full suites with local Postgres/RabbitMQ)
- [x] Prove it works: real preference save -> event -> cache row with window; legacy event keeps it; explicit clear nulls it; snapshot backfills. Logs under `proof/DPP-47/`, evidence table per criterion
- [x] Rebuild notification-service image and recreate container after V6.0.0 applies locally
- [x] Code review by Codex (GPT) and Claude Code (Claude), read-only on `git diff origin/main...HEAD` + acceptance criteria; fix valid findings and re-run affected proofs
- [ ] Push `fix/DPP-47-quiet-hours-propagation`, open PR against `main` with evidence table, link PR and DPP-47
- [ ] After merge: move DPP-47 to Done with retrospective comment; then resume DPP-26 from its plan
