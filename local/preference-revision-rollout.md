# Preference revision rollout (DPP-28)

Since DPP-9 the preference service sends through the `dpp-outbox` relay, so its database is at migration `1.2.0` and queued events must drain from its outbox before queues are checked.

This is a maintenance cutover, not a rolling deploy. Old and new versions must never handle live preference changes together.

**Database compatibility is not runtime compatibility.** The new columns are additive (`revision` has defaults), but old code starts against them only with the rollback overlay (see Rollback step 4). But an old producer changes state without advancing the revision, and a revisioned consumer ignores an event at a revision it already holds, so a mixed deployment can lose an opt-out. Legacy events (no revision) are also accepted by a revision-0 cache row, so before the bootstrap they can flip a value.

## Who owns what (from `local/rabbitmq/definitions.json` and the service config)

| Queue | Only consumer | Fed by |
|---|---|---|
| `preferences.q.user-events` | notification-preference-service | user-service (`user.student.registered`, `user.instructor.registered`) |
| `payment.q.enrollment-events` | payment-service | course-service (`course.enrollment.created`) |
| `notif.q.user-events`, `notif.q.class-events`, `notif.q.appointment-events`, `notif.q.test-events`, `notif.q.payment-events`, `notif.q.preference-updates` | notification-service | user, course, appointment, test, payment and notification-preference services |

A consumer must stay running until its queue is empty, or the drain never finishes. Direct service ports (11080 user, 11081 course, 11082 appointment, 11083 test, 11084 payment, 11085 preference, 11086 notification) bypass the gateway.

## Two different phases

- **Pre-cutover drain.** The old services keep running and the old `notification-service` keeps delivering what is already queued. Nothing here is paused.
- **Paused interval.** Starts only when both old services are stopped and every queue is verified empty. During it no producer runs, so nothing can be queued or delivered. The new `notification-service` is started only after the snapshot is queued and the domain queues are verified empty again, so its first and only work is the snapshot and it never processes a domain event against an unbootstrapped cache. If a domain queue is not empty at that check, abort and roll back; do not start the new consumer.

## Helpers (PowerShell 7, run from the repository root)

Every command below needs PowerShell 7 or later (`pwsh`). Windows PowerShell 5.1 (`powershell.exe`) is not supported and the helper file refuses to load there. Start one session and run the whole window in it:

```powershell
pwsh
. .\local\preference-revision-helpers.ps1
```

The file defines `Invoke-Docker`, `Invoke-Services`, `Invoke-Psql`, `Get-StateDigest`, `Assert-SameDigest`, `Wait-QueuesEmpty`, `Wait-OutboxDrained`, `Wait-ServiceReady`, `Assert-LoopbackOnly`, `Invoke-Snapshot` and the queue lists. Every native command is exit-code checked and every wait is bounded, so a failure throws instead of reading as "equal" or "empty". A digest must be exactly `<non-zero count> <md5>`; a missing database, a failed query or an empty table stops the procedure.

## Before the window

1. **Build the release being deployed.** `Dockerfile.service` copies `build/quarkus-app`, so `compose --build` packages whatever is already in that directory; it does not compile. On the checkout of the intended release:
   ```powershell
   .\gradlew.bat :notification-service:quarkusBuild :notification-preference-service:quarkusBuild -x test
   ```
2. **Operator-only access, applied before anything is tagged or built.** `docker-compose.maintenance.yml` re-publishes every direct port on `127.0.0.1`. `--no-build` keeps the currently running image:
   ```powershell
   Invoke-Services up -d --no-build
   Assert-LoopbackOnly (Get-ServicePortLines)
   ```
   This host must be reachable only by the operator. Outside the local stack the same restriction (network policy or firewall for ports 11080 to 11086) is a precondition. The snapshot path is not routed by the gateway but is open to any caller that holds an ADMIN token and reaches the port.
3. **Keep the images that are running now, by image ID.** Rollback restores these; it never checks out another revision and never depends on a build directory:
   ```powershell
   foreach ($s in 'notification-service','notification-preference-service') {
     if (Invoke-Docker images -q "dpp/${s}:pre-dpp28") { throw "dpp/${s}:pre-dpp28 already exists; do not overwrite the rollback target" }
     $cid = (Invoke-Services ps -q $s)
     if (-not $cid) { throw "$s is not running; nothing to keep" }
     $id = (Invoke-Docker inspect --format '{{.Image}}' $cid)
     Invoke-Docker tag $id "dpp/${s}:pre-dpp28"
   }
   ```
   Run steps 3 and 4 once per release. After an aborted attempt `:latest` already points at the new images, so step 2 would start them and step 3 would record them as the rollback target. To retry, first tag `:pre-dpp28` as `:latest` for both services, run step 2, and skip steps 3 and 4.
4. **Build the new images and tag them**, so roll-forward reuses exactly this release:
   ```powershell
   Invoke-Services build notification-service notification-preference-service
   foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:latest" "dpp/${s}:dpp28" }
   ```
   Running containers keep their old image until they are recreated in the cutover.
5. **ADMIN token, fetched now.** `user-service` is stopped later in the window and the token lives 15 minutes (`SmallRyeTokenIssuer`):
   ```powershell
   $cred = Get-Credential
   $login = Invoke-RestMethod -Method Post -Uri http://127.0.0.1:11080/api/v1/auth/login -ContentType application/json -Body (@{ email = $cred.UserName; password = $cred.GetNetworkCredential().Password } | ConvertTo-Json)
   $script:AdminToken = $login.token; $script:TokenIssued = Get-Date
   ```
   `Invoke-Snapshot` refuses a token older than 10 minutes.
   **Renewal.** `user-service` runs the `dpp-outbox` relay every 2 seconds and can publish a pending row without any HTTP request, so a restart is not harmless by itself. Renew only with the gateway stopped:
   ```powershell
   Invoke-Services up -d --no-build user-service
   Wait-ServiceReady 11080 'identity' (Invoke-Psql 'identity' "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
   # repeat the login above
   Wait-OutboxDrained
   Invoke-Services stop user-service
   Wait-QueuesEmpty $DomainQueues
   ```
   Before the pause (cutover steps 1 to 4) the consumers are alive and the final check drains. Inside the paused interval the consumers are stopped, so a non-empty domain queue there means abort and roll back. If you cannot renew, abort without having changed anything: resume as in cutover step 11.

## Enable the preference relay

The relay is off by default, so preference changes are stored but not delivered. Enable it once per environment, after both checks:

1. The `notification-service` that will consume applies revisions (DPP-28). In the cutover below this is the image tagged `:dpp28`.
2. The destination binding exists. A publish with no matching binding is still confirmed and the event is lost:
   ```powershell
   $bindings = Invoke-Docker exec dpp_rabbitmq rabbitmqctl -q list_bindings source_name destination_name routing_key
   if (-not ($bindings -match '^dpp\.events\s+notif\.q\.preference-updates\s+preference\.updated$')) { throw 'preference.updated is not bound' }
   ```

Then add `PREFERENCE_OUTBOX_RELAY_ENABLED=true` to `local/.env`, so every later `up` keeps it, and recreate the service. Outside a cutover:

```powershell
Invoke-Services up -d --no-build --force-recreate notification-preference-service
Wait-OutboxDrained 'preferences'
```

## Cutover

1. **Block user traffic:** `Invoke-Docker compose -f local/docker-compose.gateway.yml stop`.
2. **Drain the identity outbox while `user-service` still runs**, then stop the leaf producers:
   ```powershell
   Wait-OutboxDrained
   Invoke-Services stop user-service course-service appointment-service test-service
   ```
   Only `user-service` uses `:dpp-outbox` at this revision (`git grep 'project(":dpp-outbox")'`). Check any other service that adopted it the same way before it is stopped.
3. **Drain registrations and enrollments** with their consumers alive (`notification-preference-service`, `payment-service`), then stop payment-service:
   ```powershell
   Wait-QueuesEmpty 'preferences.q.user-events','payment.q.enrollment-events'
   Invoke-Services stop payment-service
   ```
4. **Pre-cutover drain of delivery queues**, old `notification-service` still running and delivering:
   `Wait-QueuesEmpty $AllQueues`
5. **Pause begins.** Stop both old services and confirm everything is empty:
   ```powershell
   Invoke-Services stop notification-service notification-preference-service
   Wait-QueuesEmpty $AllQueues
   ```
6. **Start only the new `notification-preference-service`** with its relay enabled (both checks and the `local/.env` line from "Enable the preference relay") and wait for it and its migration:
   ```powershell
   Invoke-Services up -d --no-build --force-recreate notification-preference-service
   Wait-ServiceReady 11085 'preferences' '1.2.0'
   ```
7. **Bootstrap snapshot** (events queue durably in `notif.q.preference-updates`; no consumer is running):
   ```powershell
   Invoke-Snapshot
   Wait-OutboxDrained 'preferences'
   ```
   The returned count only proves the events were stored in the outbox. The relay sends about 25 per second, so pass `-TimeoutSeconds` for more than about 2000 preferences.
8. **Gate before the new consumer starts.** The domain queues must still be empty. If this fails, abort and roll back:
   `Wait-QueuesEmpty $DomainQueues`
9. **Start the new `notification-service`** and let it consume the snapshot:
   ```powershell
   Invoke-Services up -d --no-build --force-recreate notification-service
   Wait-ServiceReady 11086 'notification' '3.0.0'
   Wait-QueuesEmpty 'notif.q.preference-updates'
   ```
10. **Verify exact keys, revisions and state.** After a snapshot every source key exists in the cache, so count and hash must be equal. On a mismatch do not resume: list the differing keys, fix the cause, repeat step 7 and this step (the snapshot is idempotent).
    ```powershell
    Assert-SameDigest (Get-StateDigest 'preferences' 'notification_preferences') (Get-StateDigest 'notification' 'preference_cache')
    ```
11. **Resume deliberately.** Drop the loopback overlay without building, so the images in use are the ones tagged above and nothing is rebuilt; then start the gateway last:
    ```powershell
    Invoke-Docker compose -f local/docker-compose.services.yml up -d --no-build
    Invoke-Docker compose -f local/docker-compose.gateway.yml start
    ```
12. After resume the new `notification-preference-service` seeds enabled preferences for new registrations without cache events. That is expected: a later full comparison needs a fresh snapshot first (see Rollback).

## Coordinated rollback (both services together, another window)

1. Repeat Before-the-window steps 2 and 5 (loopback overlay with `--no-build`, fresh token) and cutover steps 1 to 4. The new services stay running, so the drains finish.
2. **Final authoritative snapshot while both new services are healthy**, so seeded keys without cache events do not cause a false mismatch:
   ```powershell
   Invoke-Snapshot
   Wait-OutboxDrained 'preferences'
   Wait-QueuesEmpty $AllQueues
   Assert-SameDigest (Get-StateDigest 'preferences' 'notification_preferences') (Get-StateDigest 'notification' 'preference_cache')
   ```
3. Pause: `Invoke-Services stop notification-service notification-preference-service`.
4. **Restore the kept images; no checkout, no rebuild** (the maintenance overlay stays in place). The old images carry fewer migrations than the databases, and Flyway rejects that by default, so `docker-compose.rollback.yml` sets `quarkus.flyway.ignore-future-migrations` for these two services:
   ```powershell
   foreach ($s in 'notification-service','notification-preference-service') {
     Invoke-Docker image inspect "dpp/${s}:pre-dpp28" | Out-Null
     Invoke-Docker tag "dpp/${s}:pre-dpp28" "dpp/${s}:latest"
   }
   Invoke-Services -f local/docker-compose.rollback.yml up -d --no-build --force-recreate notification-service notification-preference-service
   Wait-ServiceReady 11085 'preferences' (Invoke-Psql 'preferences' "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
   Wait-ServiceReady 11086 'notification' '3.0.0'
   ```
   Flyway history is not rolled back, so the expected versions are unchanged; a ready health check proves the old code started against the newer history. Do not drop columns and do not reset any revision: a reset would let any replayed revisioned event overwrite current state.
5. Verify state without revisions (the old code does not maintain them):
   ```powershell
   Assert-SameDigest (Get-StateDigest 'preferences' 'notification_preferences' $false) (Get-StateDigest 'notification' 'preference_cache' $false)
   Wait-QueuesEmpty $AllQueues
   ```
6. Resume as in cutover step 11, adding the rollback overlay. It must be part of every `up` while the old images run:
   ```powershell
   Invoke-Docker compose -f local/docker-compose.services.yml -f local/docker-compose.rollback.yml up -d --no-build
   Invoke-Docker compose -f local/docker-compose.gateway.yml start
   ```

## Roll forward again after a rollback

While the old producer ran, state changed without revision changes, so stored revisions are stale. This is another window:

1. **Operator-only access again, keeping the rollback overlay** (without it the running old images would restart into the Flyway failure):
   ```powershell
   Invoke-Services -f local/docker-compose.rollback.yml up -d --no-build
   Assert-LoopbackOnly (Get-ServicePortLines)
   ```
2. **Fresh ADMIN token while `user-service` is still running**: repeat Before-the-window step 5.
3. Run cutover steps 1 to 5, so both services are stopped and every queue is empty.
4. Advance every revision once. This is monotonic, so nothing already sent can outrank it. Restore the new images from their tags (no rebuild of a different release):
   ```powershell
   Invoke-Psql 'preferences' 'UPDATE notification_preferences SET revision = revision + 1' | Out-Null
   foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:dpp28" "dpp/${s}:latest" }
   ```
5. Continue with cutover steps 6 to 11. The new images run without the rollback overlay.

Never lower a revision.

## Verification status

Rehearsed on disposable data, see [the report](../docs/deployment-rehearsal/2026-12-06-local-rehearsal.md).

- **Precondition:** both releases, including the one you may roll back to, must have listeners that take `JsonObject`. Without that no consumer can decode its messages, rejected messages are lost, and an empty queue does not prove that anything was processed.
- **Executed:** before-the-window steps, cutover steps 1 to 11, rollback steps 1 to 6 and roll-forward, with source and cache digests equal at each comparison, a legacy event replay, and opt-outs retained.
- **Limit:** the old release in that run was a patched baseline (pre-DPP-28 plus the listener fix). With the original build, only image restore and startup were exercised.

## Remaining limits

- Delivery is asynchronous: a change normally reaches the cache within a few seconds of the API response, up to about a minute after a broker outage, and longer for a large backlog.
- Never restore an image without the outbox while `outbox_events` in `preferences` has pending rows; they would not be sent.
- Quiet hours are not part of the revisioned event (DPP-26 and DPP-47).
