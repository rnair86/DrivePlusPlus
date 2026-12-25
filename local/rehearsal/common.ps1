#requires -Version 7.0
# Shared by the rehearsal phases. Run from the repository root in PowerShell 7 (pwsh), for example
# pwsh -File local/rehearsal/phase1-old-release.ps1, with:
#   $env:REHEARSAL_PASSWORD   password for every rehearsal account (generated per run, never committed)
#   $env:REHEARSAL_STATE      directory outside the repository for ids and tokens
$ErrorActionPreference = 'Stop'
. .\local\preference-revision-helpers.ps1
if (-not $env:REHEARSAL_PASSWORD -or -not $env:REHEARSAL_STATE) { throw 'Set REHEARSAL_PASSWORD and REHEARSAL_STATE.' }
$env:DPP_BOOTSTRAP_ADMIN_EMAIL = 'admin@rehearsal.test'
$env:DPP_BOOTSTRAP_ADMIN_PASSWORD = $env:REHEARSAL_PASSWORD
$Gateway = 'http://localhost:11000'
$IdsFile = Join-Path $env:REHEARSAL_STATE 'ids.json'

function Step([string]$Text) { "`n=== $((Get-Date).ToString('HH:mm:ss')) $Text" }

function Login([string]$Email, [string]$Base = $Gateway) {
  (Invoke-RestMethod -Method Post -Uri "$Base/api/v1/auth/login" -ContentType application/json -Body (@{ email = $Email; password = $env:REHEARSAL_PASSWORD } | ConvertTo-Json)).token
}

function Api([string]$Method, [string]$Path, [string]$Token, $Body) {
  $p = @{ Method = $Method; Uri = "$Gateway$Path"; Headers = @{} }
  if ($Token) { $p.Headers.Authorization = "Bearer $Token" }
  if ($null -ne $Body) { $p.Body = ($Body | ConvertTo-Json -Depth 5); $p.ContentType = 'application/json' }
  Invoke-RestMethod @p
}

function Get-Status([string]$Method, [string]$Path, [string]$Token, [string]$Base = $Gateway) {
  $headers = @{}
  if ($Token) { $headers.Authorization = "Bearer $Token" }
  [int](Invoke-WebRequest -Method $Method -Uri "$Base$Path" -Headers $headers -SkipHttpErrorCheck).StatusCode
}

function Wait-AllReady([int[]]$Ports = (11080..11086), [int]$TimeoutSeconds = 180) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  foreach ($port in $Ports) {
    while ($true) {
      try { if ((Invoke-WebRequest "http://127.0.0.1:$port/q/health/ready" -TimeoutSec 3 -SkipHttpErrorCheck).StatusCode -eq 200) { break } } catch { }
      if ((Get-Date) -gt $deadline) { throw "port $port not ready" }
      Start-Sleep -Seconds 2
    }
  }
  "ready: $($Ports -join ',')"
}

function Wait-Until([string]$What, [scriptblock]$Condition, [int]$TimeoutSeconds = 60) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  while (-not (& $Condition)) {
    if ((Get-Date) -gt $deadline) { throw "Timed out waiting for $What" }
    Start-Sleep -Seconds 2
  }
}

function Get-LogCount([string]$UserId, [string]$Type) {
  [int](Invoke-Psql 'notification' "SELECT count(*) FROM notification_log WHERE user_id = '$UserId' AND event_type = '$Type'")
}

# Creates and pays an invoice through the gateway, then returns how notification-service handled payment.received.
function Send-PaymentNotification([string]$AdminToken, [string]$StudentId) {
  $before = Get-LogCount $StudentId 'PAYMENT_RECEIVED'
  $invoice = Api Post '/api/v1/invoices' $AdminToken @{ studentId = $StudentId; amount = 50; dueDate = '2030-01-01' }
  Api Post "/api/v1/invoices/$($invoice.id)/payments" $AdminToken @{ amount = 50; method = 'CASH' } | Out-Null
  Wait-Until "payment notification for $StudentId" { (Get-LogCount $StudentId 'PAYMENT_RECEIVED') -gt $before }
  Invoke-Psql 'notification' "SELECT status FROM notification_log WHERE user_id = '$StudentId' AND event_type = 'PAYMENT_RECEIVED' ORDER BY sent_at DESC LIMIT 1"
}

function Show-Images {
  foreach ($s in 'notification-service','notification-preference-service') {
    $cid = (docker compose -f local/docker-compose.services.yml ps -a -q $s)
    $running = if ($cid) { (docker inspect --format '{{.Image}}' $cid).Substring(7, 12) } else { 'no-container' }
    $tags = foreach ($t in 'latest','pre-dpp28','dpp28','old-release') {
      $id = docker image inspect --format '{{.Id}}' "dpp/${s}:$t" 2>$null
      if ($id) { "$t=$($id.Substring(7, 12))" }
    }
    "$s container=$running $($tags -join ' ')"
  }
}

function Show-OptOuts {
  "source opt-outs (user/event/revision): $((Invoke-Psql 'preferences' 'select left(user_id::text,8) || ''/'' || event_type || ''/r'' || revision from notification_preferences where not enabled order by 1') -join ' ')"
  "cache  opt-outs (user/event/revision): $((Invoke-Psql 'notification' 'select left(user_id::text,8) || ''/'' || event_type || ''/r'' || revision from preference_cache where not enabled order by 1') -join ' ')"
}

function Compare-State([bool]$WithRevision = $true) {
  try {
    $source = Get-StateDigest 'preferences' 'notification_preferences' $WithRevision
    $cache = Get-StateDigest 'notification' 'preference_cache' $WithRevision
    Assert-SameDigest $source $cache
    "DIGESTS EQUAL (rows $($source.Split(' ')[0]), revisions $(if ($WithRevision) { 'included' } else { 'excluded' }))"
  } catch { "VERIFICATION FAILED: $($_.Exception.Message)" }
}

# Counts deserialization or processing failures in every running application container.
function Show-ConsumerFailures {
  $hits = foreach ($c in (docker ps --filter 'label=com.docker.compose.project=dpp_local_services' --format '{{.Names}}')) {
    docker logs $c 2>&1 | Select-String 'SRMSG00200|ClassCastException|SRMSG17013' | ForEach-Object { "$c $($_.Line)" }
  }
  "consumer failures in running containers: $(@($hits).Count)"
  @($hits) | Select-Object -First 3
}

function Set-Preference([string]$Name, [string]$UserId, [string]$EventType, [bool]$Enabled) {
  Api Put "/api/v1/users/$UserId/preferences/$EventType/EMAIL" (Login "$Name@rehearsal.test") @{ enabled = $Enabled } | Out-Null
}

function Get-CacheRow([string]$UserId, [string]$EventType) {
  Invoke-Psql 'notification' "SELECT enabled || '/r' || revision FROM preference_cache WHERE user_id = '$UserId' AND event_type = '$EventType'"
}

function Invoke-Management([string]$Method, [string]$Path, $Body) {
  # $env:REHEARSAL_RABBIT_AUTH is 'user:password' of the local broker.
  $p = @{ Method = $Method; Uri = "http://127.0.0.1:11673/api/$Path"; ContentType = 'application/json'
    Headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes($env:REHEARSAL_RABBIT_AUTH)) } }
  if ($null -ne $Body) { $p.Body = ($Body | ConvertTo-Json -Depth 6) }
  Invoke-RestMethod @p
}
