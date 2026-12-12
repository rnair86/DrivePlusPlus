# Plan DPP-26: Defer notifications during quiet hours in the school time zone

Branch: `fix/DPP-26-quiet-hours-deferral` in `.worktrees/DPP-26-quiet-hours-deferral`, stacked on
`fix/DPP-47-quiet-hours-propagation` (PR #43) because DPP-47 was chosen to land first as its own PR;
this PR targets the DPP-47 branch and retargets to `main` once #43 merges.
Ticket type: Bug. Story points: 3.
User-confirmed decisions (2026-12-12): seams as listed in Implementation Strategy; relevance expiry
for appointment reminders (`startAt`), test reminders (`scheduledAt`), and class session starts
(`sessionDate`+`startTime`, or rescheduled `newDate`+`newStartTime`, in the school zone); other
events never expire. DPP-47 propagation is delivered by the base branch, not duplicated here.

## Brief Description

Notifications currently ignore saved quiet hours because the `preference.updated` event and the
notification-service preference cache omit `quietHoursStart`/`quietHoursEnd`, and there is no school
time zone in notification-service. This ticket adds: (1) quiet-hours propagation from
notification-preference-service into the cache (DPP-47 subset, see below), (2) a quiet-hours
calculator in the school zone, (3) persisting due deliveries as `DEFERRED` with an earliest send
time, template values, and a relevance instant when the event carries one, and (4) a scheduled
worker that, when a deferred row becomes due, rechecks enabled state, current quiet hours, and
relevance before sending with the same provider key and claim uniqueness (DPP-29, already merged).

Acceptance criteria from DPP-26:

- Delivery outside quiet hours can proceed. Inside quiet hours it stays pending until the window ends.
- Same-day, overnight, and daylight-saving boundary cases are covered.
- Deferred records survive a restart. Preference changes and stale reminders are handled before
  sending, and repeated events never produce duplicate sends.

## Implementation Strategy

Findings from code reading on `origin/main`:

- `PreferenceCacheEntry`, `PreferenceCacheJpaEntity`, and `PreferenceUpdatedPayload` (both sides)
  carry only `enabled` and `revision`. DPP-47 (the prerequisite) is still `To Do` in Jira and has
  no branch or code on main, while DPP-29 (claim/dedup) is merged. So the cache the ticket assumes
  does not exist yet and must be built as part of this change or the feature can never trigger.
- `ProcessDomainEventUseCase` sends synchronously in the listener transaction. Template values
  (`sessionDate`, `startTime`, ...) exist only in memory; a deferred send later cannot re-render
  without persisting them. Recipient address is re-resolved through `RecipientEmailLookup`, and the
  template row is in the DB, so those two do not need persisting.
- Relevance instants exist in payloads today: `appointment.reminder.due` carries `startAt`
  (Instant), `test.reminder.due` carries `scheduledAt` (Instant), class session events carry
  `sessionDate` + `startTime` (LocalDate/LocalTime, school-zone wall clock). Other events carry no
  start instant and never expire.
- appointment-service already defines the school-zone pattern to reuse:
  `school.time-zone=${SCHOOL_TIME_ZONE}`, `%test.school.time-zone=America/New_York`, and a
  `SchoolTimeZoneProducer` (`@Startup`, fails fast on invalid zone). `quarkus-scheduler` is already
  used by appointment, payment, and test services (`@Scheduled` jobs); notification-service does
  not have it yet.
- Claim flow (DPP-29): `beginClaim` inserts `CLAIMED` with `ON CONFLICT DO NOTHING` on
  `(source_event_id, user_id, channel)`; `withOwnedClaim` locks the row, rejects claims older than
  the dedup window (24h default) as `UNCERTAIN`, runs the provider call, then writes the outcome.
  A deferred row must not be aged out by this window while it waits, so deferral completes the
  claim with status `DEFERRED` and the due-processing path revalidates before sending.

Planned seams (TDD, confirmed with user before coding):

1. Pure quiet-hours calculator (new core function, no framework): given `now`, `ZoneId`, nullable
   start/end `LocalTime`, returns the next allowed send instant or `null` when not in quiet hours.
   Catches same-day, overnight, DST spring-forward/fall-back, and degenerate windows. Unit tests only.
2. `ProcessDomainEventUseCase` (existing seam, in-memory fakes in `NotificationUseCasesTest`):
   in quiet hours -> one `DEFERRED` row with earliest send time, no sender call, no outcome event;
   outside -> unchanged behaviour. Also covers DPP-47 cache upsert semantics at the use-case level.
3. New `ProcessDeferredDeliveriesUseCase` (public seam, same fake style): due row whose preference
   was disabled -> `SUPPRESSED_BY_PREFERENCE`; still in (changed) quiet hours -> stays `DEFERRED`
   with updated earliest send time; relevance instant already passed -> `EXPIRED`; otherwise sends
   once with the stored provider key and publishes `notification.sent`/`notification.failed` as today.
4. Messaging seams: `NotificationListenerTest` (preference event with quiet hours, legacy event
   without them), `PreferenceUpdatedEnvelopeJsonTest` if payload shape changes.
5. Repository integration (`PanacheNotificationRepositoriesTest`, needs local Postgres):
   quiet-hours columns round-trip through the cache upsert, `DEFERRED` rows persist and are found
   by due query, re-defer updates the earliest send time, duplicate events still produce one row.

Steps:

1. Calculator first (red-green): `nextAllowedSendTime` in core models/usecase package.
2. DPP-47 propagation: add nullable `quietHoursStart`/`quietHoursEnd` to the producer payload
   (`notification-preference-service`, always sent, null = cleared) and to the consumer payload
   with presence detection (absent field = legacy event, keep cached quiet hours; explicit null =
   cleared). Add `LocalTime` columns to `preference_cache` (migration V6.0.0), thread through
   `PreferenceCacheEntry`, entity, `UpdatePreferenceCacheUseCase`, listener, and the conditional
   upsert SQL (revision rule unchanged).
3. School zone: copy the producer pattern into notification-service (`school.time-zone` config,
   `%test` = `America/New_York`), inject `ZoneId` into the use cases.
4. Deferred persistence: migration V7.0.0 adds `DEFERRED`/`EXPIRED` to the status check, plus
   `next_attempt_at TIMESTAMPTZ`, `template_values TEXT` (JSON object), and `relevant_until
   TIMESTAMPTZ` columns on `notification_log`. `NotificationLogEntry` gains nullable fields.
   `beginClaim` claim path stays; deferral is written as the claim outcome via `withOwnedClaim`
   (outcome carries the new columns), so uniqueness and provider-key stability are preserved.
5. `ProcessDomainEventUseCase`: after claim, if in quiet hours, complete as `DEFERRED` with the
   computed send time, serialized template values, and relevance instant from the event (new
   optional parameter on `execute`, filled by `DomainEventMapping` from `startAt`/`scheduledAt`/
   `sessionDate+startTime` in the school zone). No outcome event published for `DEFERRED`.
6. Deferred worker: repository query for `DEFERRED` rows with `next_attempt_at <= now` (batch cap),
   `ProcessDeferredDeliveriesUseCase` rechecks preference/quiet/relevance and either re-defers,
   suppresses, expires, or sends through the existing owned-claim mechanics, then publishes the
   outcome event. A `@Scheduled` job (every 1m, virtual thread, same style as
   `AppointmentReminderJob`) calls it. Retrieval and completion must be atomic enough that two
   workers do not double-send: transition `DEFERRED -> CLAIMED` with a conditional update (or lock
   `FOR UPDATE SKIP LOCKED`) before sending, reusing the provider key.
7. Docs: update system design doc and service README/PLAN notes only where behaviour changed.

Out of scope: DPP-35/DPP-37 reminder-content work (already landed in appointment/test services),
API changes, other services' migrations.

## Impacted Services

- `notification-service` (main change): core models, `ProcessDomainEventUseCase`,
  `UpdatePreferenceCacheUseCase`, new deferred use case and scheduled job, Panache repositories,
  mappers, JPA entities, `PreferenceUpdatedListener`, `DomainEventMapping`/`DomainEventListener`,
  migrations V6-V7, `application.properties` (`school.time-zone`, scheduler), `build.gradle.kts`
  (add `io.quarkus:quarkus-scheduler`, already used by three sibling services).
- `notification-preference-service` (DPP-47 subset only): `PreferenceUpdatedPayload` gains nullable
  `quietHoursStart`/`quietHoursEnd`; `toPayload()` sends them. No schema change (columns exist).
- No change to appointment, test, course, payment, or user services. Existing `preference.updated`
  consumers are only notification-service.
- Database: `notification-service` Postgres schema only (`preference_cache` +2 columns,
  `notification_log` +3 columns, status check extended). No data migration needed; existing cache
  rows get NULL quiet hours (= no quiet hours, today's behaviour) until the next preference event
  or a snapshot republish (`PublishPreferenceSnapshotUseCase` already exists for backfill).

## Architecture Justification

- Deferral reuses the DPP-29 claim row instead of a new pending-delivery table: the unique key
  `(source_event_id, user_id, channel)` and stable `providerKey` already give exactly-once send
  semantics and duplicate suppression, and ticket step 4 asks for suppression/expiry "on the same
  delivery record". A second table would need its own dedup and join logic.
- A polling worker over `DEFERRED` rows (existing `@Scheduled` pattern in sister services) was
  chosen over RabbitMQ delayed queues/exchanges: it survives restarts with no broker topology
  change, rechecks current preference state at send time from the cache, and keeps the broker
  contract unchanged. Delayed messages cannot recheck DB state without the same worker anyway.
- Quiet-hours calculation is a pure core function over `(Instant, ZoneId, LocalTime, LocalTime)`:
  unit-testable without Quarkus, and DST behaviour comes from `java.time` zone rules
  (`ZonedDateTime`/`LocalDateTime.atZone` gap/overlap handling) rather than hand-rolled offsets.
- The school-zone producer is copied from appointment-service instead of inventing a new config
  name, so one `SCHOOL_TIME_ZONE` env var configures every service consistently and invalid zones
  fail at startup.
- Legacy preference events (no quiet-hours fields) keep cached quiet hours rather than clearing
  them, matching the DPP-28 revision approach: only an explicit field from a new producer changes
  the cache. This avoids an old producer wiping settings during rollout.
- Template values are persisted as a small JSON text column rather than new typed columns per
  event type: values are already a `Map<String, String>` at the seam, and new event types should
  not need migrations.

## Risk Assessment

- Dedup window: a `CLAIMED` row older than 24h becomes `UNCERTAIN`. Deferral completes the claim
  immediately as `DEFERRED`, so the window does not apply while waiting; due processing must
  transition back to `CLAIMED` with a fresh `claimed_at` (or bypass the age check) before sending,
  otherwise long quiet windows (start == end edge, or repeated re-defer) could strand rows.
  Mitigation: re-defer updates `next_attempt_at` only; the send path claims the deferred row
  atomically and resets `claimed_at=now` under the same conditional update that guards status.
- Double-send by concurrent workers: two schedulers (or scheduler + redelivery) could pick the
  same due row. Mitigation: single conditional `UPDATE ... WHERE status='DEFERRED' AND
  next_attempt_at = ?` (or `FOR UPDATE SKIP LOCKED`) gates the send, plus the stable provider key
  dedups at the provider if both races pass.
- DST edges: window end inside a spring-forward gap resolves forward per `atZone` rules; fall-back
  overlap picks the earlier offset. Tests must pin both transitions for America/New_York
  (2026-03-08 spring forward, 2026-11-01 fall back).
- Equal start/end (e.g. 07:00-07:00): treat as no quiet hours (empty window), consistent with a
  user saving the same value; must not defer for 24h. One-sided null (only start or only end):
  treat as no quiet hours, matching "both endpoints" in DPP-47 acceptance.
- Producer/consumer rollout: new consumer with old producer keeps old cache values (safe); new
  producer with old consumer drops unknown fields (safe, today's behaviour). Snapshot republish
  backfills windows without user edits, per DPP-47.
- Flyway: V6/V7 added once on the shared local Postgres; tests migrate at start, so the local
  service image must be rebuilt/recreated in the same session (per AGENTS.md) before calling
  local startup done. Never edit V6/V7 after applying.
- Relevance expiry for class sessions uses `sessionDate`+`startTime` in the school zone; a
  cancelled/rescheduled session's deferred notification may still send if its own start has not
  passed. Ticket only requires start-passed expiry, not source revalidation against course-service.
- Notification history API will now surface `DEFERRED`/`EXPIRED` rows; DTO shape unchanged
  (status is already a string field), so this is additive.

## Execution Checklist

- [ ] Confirm seams and DPP-47 scope with user (TDD rule: no test at an unconfirmed seam)
- [ ] Red: quiet-hours calculator tests (same-day, overnight, DST spring/fall, equal/one-sided/null windows)
- [ ] Green: calculator in core; calculator tests pass
- [ ] Red: `ProcessDomainEventUseCase` defers inside quiet hours, sends outside (fake harness, fixed instants via relative windows or injected clock seam as confirmed)
- [ ] Green: deferral via claim outcome `DEFERRED` + persisted template values/relevance; no outcome event while deferred
- [ ] Red: deferred processing rechecks disabled preference, changed quiet hours (re-defer), expired relevance, and sends when due with same provider key
- [ ] Green: `ProcessDeferredDeliveriesUseCase` + due-row repository query + atomic DEFERRED->CLAIMED transition
- [ ] Red: preference propagation (producer payload, legacy-absent vs explicit-clear, cache columns)
- [ ] Green: payload/entity/mapper/upsert changes on both services; snapshot backfill covers existing rows
- [ ] Green: `SchoolTimeZoneProducer` + `school.time-zone` config in notification-service; relevance instants from DomainEventMapping
- [ ] Green: `@Scheduled` deferred worker job; add `quarkus-scheduler` dependency
- [ ] Integration: extend `PanacheNotificationRepositoriesTest` and `NotificationListenerTest`; deferred row survives repository round-trip and due query ordering
- [ ] Run `./gradlew.bat :notification-service:test :notification-preference-service:test` with local Postgres/RabbitMQ up; rebuild notification image and recreate container after migrations
- [ ] Prove it works: local run calling the real flow (preference event with quiet hours -> domain event -> DEFERRED row -> due processing -> sent), logs saved under `proof/DPP-26/`, evidence table per acceptance criterion
- [ ] Code review by Codex (GPT) and Claude Code (Claude), read-only on `git diff origin/main...HEAD` + acceptance criteria; fix valid findings, re-run affected proofs
- [ ] Update system design doc for the deviations (scheduler job, new statuses/columns, producer payload)
- [ ] Push `fix/DPP-26-quiet-hours-deferral`, open PR against `main` with evidence table, link PR and DPP-26
