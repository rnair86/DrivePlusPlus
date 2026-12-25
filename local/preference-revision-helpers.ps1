#requires -Version 7.0
# Helpers for local/preference-revision-rollout.md. Dot-source from the repository root:  . .\local\preference-revision-helpers.ps1
# Every native command is checked: a failure throws, so a broken check can never read as "equal" or "empty".

function Assert-Native([string]$What) {
  if ($LASTEXITCODE -ne 0) { throw "$What failed with exit code $LASTEXITCODE" }
}

function Invoke-Docker {
  docker @args
  Assert-Native "docker $($args -join ' ')"
}

function Invoke-Services { Invoke-Docker compose -f local/docker-compose.services.yml -f local/docker-compose.maintenance.yml @args }

function Invoke-Psql([string]$Db, [string]$Sql) {
  $out = docker exec dpp_postgres psql -U postgres -d $Db -v ON_ERROR_STOP=1 -At -c $Sql 2>&1
  if ($LASTEXITCODE -ne 0) { throw "psql failed on database '$Db': $($out -join ' ')" }
  $out
}

function Get-StateDigest([string]$Db, [string]$Table, [bool]$WithRevision = $true) {
  $rev = if ($WithRevision) { " || '|' || revision" } else { "" }
  $out = Invoke-Psql $Db "SELECT count(*) || ' ' || coalesce(md5(string_agg(user_id || '|' || event_type || '|' || channel || '|' || enabled$rev, ',' ORDER BY user_id, event_type, channel)), '-') FROM $Table"
  if (@($out).Count -ne 1 -or $out -notmatch '^[1-9]\d* [0-9a-f]{32}$') {
    throw "Invalid or empty digest from ${Db}.${Table}: '$out'. Expected '<count> <md5>' with a non-zero count."
  }
  $out
}

function Assert-SameDigest([string]$Source, [string]$Cache) {
  if ([string]::IsNullOrWhiteSpace($Source) -or [string]::IsNullOrWhiteSpace($Cache) -or $Source -ne $Cache) {
    throw "Cache differs from source: '$Source' vs '$Cache'"
  }
}

function Get-QueueDepth {
  $out = docker exec dpp_rabbitmq rabbitmqctl -q list_queues name messages_ready messages_unacknowledged
  Assert-Native 'rabbitmqctl list_queues'
  $rows = $out |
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

# user-service runs the dpp-outbox relay every 2 seconds and publishes without any HTTP request.
function Wait-OutboxDrained([string]$Db = 'identity', [int]$TimeoutSeconds = 120) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds); $clean = 0
  while ((Get-Date) -lt $deadline) {
    $pending = [int](Invoke-Psql $Db 'SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND suppressed_at IS NULL')
    if ($pending -eq 0) { $clean++ } else { $clean = 0 }
    if ($clean -ge 2) { return }
    Start-Sleep -Seconds 3
  }
  throw "Outbox in '$Db' still has pending rows."
}

# Passes only when every line shows a loopback-only publication. Input is `docker ps --format '{{.Names}} {{.Ports}}'` lines.
function Assert-LoopbackOnly([string[]]$Lines) {
  $open = $Lines | Where-Object { $_ -match '(0\.0\.0\.0|\[::\]):80(8[0-6])->' }
  if ($open) { throw "Service ports published on all interfaces: $($open -join '; ')" }
}

function Get-ServicePortLines {
  $out = docker ps --filter 'label=com.docker.compose.project=dpp_local_services' --format '{{.Names}} {{.Ports}}'
  Assert-Native 'docker ps'
  $out
}

# Bounded wait for the service to report ready, then require the expected migration. A TCP connect is not enough:
# Docker accepts connections on a published port before the application inside is listening.
function Wait-ServiceReady([int]$Port, [string]$Db, [string]$FlywayVersion, [int]$TimeoutSeconds = 180) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  while ((Get-Date) -lt $deadline) {
    $status = try { (Invoke-WebRequest "http://127.0.0.1:$Port/q/health/ready" -TimeoutSec 3 -SkipHttpErrorCheck).StatusCode } catch { 0 }
    if ($status -eq 200) {
      $latest = Invoke-Psql $Db 'SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1'
      if ($latest -ne $FlywayVersion) { throw "Expected Flyway $FlywayVersion in '$Db' but found '$latest'." }
      return
    }
    Start-Sleep -Seconds 3
  }
  throw "Service on port $Port did not become ready within $TimeoutSeconds seconds."
}

function Assert-TokenFresh {
  if (((Get-Date) - $script:TokenIssued).TotalMinutes -ge 10) { throw 'ADMIN token is older than 10 minutes (TTL is 15). Renew it, see the runbook.' }
}

function Invoke-Snapshot {
  Assert-TokenFresh
  Invoke-RestMethod -Method Post -Uri http://127.0.0.1:11085/api/v1/preferences/snapshot -Headers @{ Authorization = "Bearer $script:AdminToken" }
}

$DomainQueues = 'preferences.q.user-events','payment.q.enrollment-events','notif.q.user-events','notif.q.class-events','notif.q.appointment-events','notif.q.test-events','notif.q.payment-events'
$AllQueues = $DomainQueues + 'notif.q.preference-updates'
