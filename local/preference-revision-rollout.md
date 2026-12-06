# Preference revision rollout (DPP-28)

This is a maintenance cutover, not a rolling deploy. Old and new versions must never handle live preference changes together.

**Database compatibility is not runtime compatibility.** The new columns are additive and old code still starts against them (`revision` has defaults). But an old producer changes state without advancing the revision, and a revisioned consumer ignores an event at a revision it already holds, so a mixed deployment can lose an opt-out. Legacy events (no revision) are also accepted by a revision-0 cache row, so before the bootstrap they can flip a value.

## Who owns what (from `local/rabbitmq/definitions.json` and the service config)

| Queue | Only consumer | Fed by |
|---|---|---|
| `preferences.q.user-events` | notification-preference-service | user-service (`user.student.registered`, `user.instructor.registered`) |
| `payment.q.enrollment-events` | payment-service | course-service (`course.enrollment.created`) |
| `notif.q.user-events`, `notif.q.class-events`, `notif.q.appointment-events`, `notif.q.test-events`, `notif.q.payment-events`, `notif.q.preference-updates` | notification-service | user, course, appointment, test, payment and notification-preference services |

A consumer must stay running until its queue is empty, or the drain never finishes. Direct service ports (8080 user, 8081 course, 8082 appointment, 8083 test, 8084 payment, 8085 preference, 8086 notification) bypass the gateway.

## Two different phases

- **Pre-cutover drain.** The old services keep running and the old `notification-service` keeps delivering what is already queued. Nothing here is paused.
- **Paused interval.** Starts only when both old services are stopped and every queue is verified empty. During it no producer runs, so nothing can be queued or delivered. The new `notification-service` is started only after the snapshot is queued and the domain queues are verified empty again, so its first and only work is the snapshot and it never processes a domain event against an unbootstrapped cache. If a domain queue is not empty at that check, abort and roll back; do not start the new consumer.

## Helpers (PowerShell, run from the repository root)

```powershell
function Invoke-Services { docker compose -f local/docker-compose.services.yml -f local/docker-compose.maintenance.yml @args }
function Invoke-Psql([string]$Db, [string]$Sql) { docker exec dpp_postgres psql -U postgres -d $Db -At -c $Sql }
function Get-QueueDepth {
  $rows = docker exec dpp_rabbitmq rabbitmqctl -q list_queues name messages_ready messages_unacknowledged |
    Where-Object { $_ -match '^\S+\s+\d+\s+\d+$' } |
    ForEach-Object { $f = $_ -split '\s+'; [pscustomobject]@{ Name = $f[0]; Ready = [int]$f[1]; Unacked = [int]$f[2] } }
  if (-not $rows) { throw 'Could not read queue depths from RabbitMQ.' }
  $rows
}
function Wait-QueuesEmpty([string[]]$Names, [int]$TimeoutSeconds = 300) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds); $clean = 0
  while ((Get-Date) -lt $deadline) {
    $depth = Get-QueueDepth
    $missing = $Names | Where-Object { $_ -notin $depth.Name }
    if ($missing) { throw "Queue not found: $($missing -join ', ')" }
    $busy = $depth | Where-Object { $_.Name -in $Names -and ($_.Ready -ne 0 -or $_.Unacked -ne 0) }
    if ($busy) { $clean = 0 } else { $clean++ }
    if ($clean -ge 2) { return }
    Start-Sleep -Seconds 3
  }
  throw "Queues not empty: $($Names -join ', ')"
}
function Get-StateDigest([string]$Db, [string]$Table, [bool]$WithRevision = $true) {
  $rev = if ($WithRevision) { " || '|' || revision" } else { "" }
  Invoke-Psql $Db "SELECT count(*) || ' ' || coalesce(md5(string_agg(user_id || '|' || event_type || '|' || channel || '|' || enabled$rev, ',' ORDER BY user_id, event_type, channel)), '-') FROM $Table"
}
function Assert-TokenFresh { if (((Get-Date) - $script:TokenIssued).TotalMinutes -ge 10) { throw 'ADMIN token is older than 10 minutes (TTL is 15). Renew it, see Token below.' } }
function Invoke-Snapshot {
  Assert-TokenFresh
  Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8085/api/v1/preferences/snapshot -Headers @{ Authorization = "Bearer $script:AdminToken" }
}
$DomainQueues = 'preferences.q.user-events','payment.q.enrollment-events','notif.q.user-events','notif.q.class-events','notif.q.appointment-events','notif.q.test-events','notif.q.payment-events'
$AllQueues = $DomainQueues + 'notif.q.preference-updates'
```

## Before the window

1. **Operator-only access.** `docker-compose.maintenance.yml` re-publishes every direct port on `127.0.0.1` only. Apply it, then confirm no service port is published on all interfaces:
   ```powershell
   Invoke-Services up -d
   docker ps --format '{{.Names}} {{.Ports}}' | Select-String '0\.0\.0\.0:80'   # must print nothing
   ```
   This host must be reachable only by the operator. Outside the local stack, the same restriction (network policy or firewall for ports 8080 to 8086) is a precondition; the snapshot path is not routed by the gateway but is open to any caller that holds an ADMIN token and reaches the port.
2. **ADMIN token, fetched now.** `user-service` is stopped later in the window and the token lives 15 minutes (`SmallRyeTokenIssuer`):
   ```powershell
   $cred = Get-Credential
   $login = Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8080/api/v1/auth/login -ContentType application/json -Body (@{ email = $cred.UserName; password = $cred.GetNetworkCredential().Password } | ConvertTo-Json)
   $script:AdminToken = $login.token; $script:TokenIssued = Get-Date
   ```
   `Invoke-Snapshot` refuses a token older than 10 minutes. **Token renewal (safe):** with the gateway still stopped, `Invoke-Services up -d user-service`, repeat the login above, then `Invoke-Services stop user-service`. It publishes only when it receives a request, and none can arrive. If you cannot renew, abort: restart the old pipeline (steps 11 and 12) without having changed anything.

## Cutover

1. **Block user traffic:** `docker compose -f local/docker-compose.gateway.yml stop`.
2. **Stop the leaf producers** (nothing consumes their output queues except the services still running):
   `Invoke-Services stop user-service course-service appointment-service test-service`
3. **Drain registrations and enrollments** with their consumers alive (`notification-preference-service`, `payment-service`), then stop payment-service:
   ```powershell
   Wait-QueuesEmpty 'preferences.q.user-events','payment.q.enrollment-events'
   Invoke-Services stop payment-service
   ```
4. **Pre-cutover drain of delivery queues**, old `notification-service` still running and delivering:
   `Wait-QueuesEmpty ($AllQueues)`
5. **Pause begins.** Stop both old services and confirm everything is empty:
   ```powershell
   Invoke-Services stop notification-service notification-preference-service
   Wait-QueuesEmpty $AllQueues
   ```
6. **Start only the new `notification-preference-service`** and confirm its migration ran:
   ```powershell
   Invoke-Services up -d --build notification-preference-service
   Invoke-Psql 'preferences' "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1"   # 1.1.0
   ```
   Wait until `Test-NetConnection 127.0.0.1 -Port 8085` succeeds.
7. **Bootstrap snapshot** (events queue durably in `notif.q.preference-updates`; no consumer is running):
   `Invoke-Snapshot`
   The returned count only proves the events were submitted.
8. **Gate before the new consumer starts.** The domain queues must still be empty. If this fails, abort and roll back:
   `Wait-QueuesEmpty $DomainQueues`
9. **Start the new `notification-service`** and let it consume the snapshot:
   ```powershell
   Invoke-Services up -d --build notification-service
   Invoke-Psql 'notification' "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1"   # 3.0.0
   Wait-QueuesEmpty 'notif.q.preference-updates'
   ```
10. **Verify exact keys, revisions and state.** After a snapshot every source key exists in the cache, so count and hash must be equal. On a mismatch do not resume: list the differing keys, fix the cause, repeat step 7 and this step (the snapshot is idempotent).
    ```powershell
    $source = Get-StateDigest 'preferences' 'notification_preferences'
    $cache  = Get-StateDigest 'notification' 'preference_cache'
    if ($source -ne $cache) { throw "Cache differs from source: $source vs $cache" }
    ```
11. **Resume services**, restoring the normal port publishing, then the gateway last:
    ```powershell
    docker compose -f local/docker-compose.services.yml up -d
    docker compose -f local/docker-compose.gateway.yml start
    ```
12. After resume, new `notification-preference-service` seeds enabled preferences for new registrations without cache events. That is expected: a later full comparison needs a fresh snapshot first (see Rollback).

## Coordinated rollback (both services together, another window)

1. Repeat Before-the-window step 2 (fresh token) and cutover steps 1 to 4. The new services stay running, so the drains finish.
2. **Final authoritative snapshot while both new services are healthy**, so seeded keys without cache events do not cause a false mismatch:
   ```powershell
   Invoke-Snapshot
   Wait-QueuesEmpty $AllQueues
   if ((Get-StateDigest 'preferences' 'notification_preferences') -ne (Get-StateDigest 'notification' 'preference_cache')) { throw 'Cache differs from source' }
   ```
3. Pause: `Invoke-Services stop notification-service notification-preference-service`.
4. Check out the previous release, then start the old versions:
   `Invoke-Services up -d --build notification-service notification-preference-service`
   Do not drop columns and do not reset any revision. A reset would let any replayed revisioned event overwrite current state. Flyway ignores applied migrations that are newer than the local ones by default; confirm both old services started cleanly before continuing.
5. Verify state without revisions (the old code does not maintain them):
   ```powershell
   if ((Get-StateDigest 'preferences' 'notification_preferences' $false) -ne (Get-StateDigest 'notification' 'preference_cache' $false)) { throw 'Cache differs from source' }
   Wait-QueuesEmpty $AllQueues
   ```
6. Resume as in cutover step 11.

## Roll forward again after a rollback

While the old producer ran, state changed without revision changes, so stored revisions are stale. In a window with both services stopped (cutover steps 1 to 5), advance every revision once. This is monotonic, so nothing already sent can outrank it:

```powershell
Invoke-Psql 'preferences' 'UPDATE notification_preferences SET revision = revision + 1'
```

Then continue with cutover step 6. Never lower a revision.

## Remaining limits

- Events are sent after the write commits, but the send is not durable: a broker or process failure right after commit loses the event. Later writes carry a higher revision and the snapshot repairs the cache. Durable delivery is DPP-9.
- Quiet hours are not part of the revisioned event (DPP-26 and DPP-47).
