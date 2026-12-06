# Rollback and roll-forward per the runbook, on the disposable volumes. The cache comparisons are reported, not
# assumed: while consumers cannot deserialize events they fail, so this proves image and source-data mechanics only.
. .\local\rehearsal\common.ps1
$ids = Get-Content $IdsFile | ConvertFrom-Json
$FromRollback4 = $args -contains 'from-rollback-4'

function Show-OptOuts {
  "source opt-outs (user/event/revision): $((Invoke-Psql 'preferences' 'select left(user_id::text,8) || ''/'' || event_type || ''/r'' || revision from notification_preferences where not enabled order by 1') -join ' ')"
  "cache rows: $(Invoke-Psql 'notification' 'select count(*) from preference_cache')"
}

function Compare-State([bool]$WithRevision) {
  try {
    Assert-SameDigest (Get-StateDigest 'preferences' 'notification_preferences' $WithRevision) (Get-StateDigest 'notification' 'preference_cache' $WithRevision)
    'DIGESTS EQUAL'
  } catch { "VERIFICATION FAILED: $($_.Exception.Message)" }
}

function Show-ConsumerFailures([string]$Service) {
  docker logs "dpp_local_services-$Service-1" 2>&1 |
    Select-String 'SRMSG00200: The method (\S+) has thrown an exception: java.lang.ClassCastException: class (\S+)' |
    ForEach-Object { "$($_.Matches[0].Groups[1].Value -replace 'org\.rnair\.driveplusplus\.','') <- $($_.Matches[0].Groups[2].Value)" } |
    Group-Object | ForEach-Object { "consumer failure: $($_.Count) x $($_.Name)" }
}

function Set-OptOut([string]$Name, [string]$UserId, [string]$EventType) {
  Api Put "/api/v1/users/$UserId/preferences/$EventType/EMAIL" (Login "$Name@rehearsal.test") @{ enabled = $false } | Out-Null
}

function Start-Release([string[]]$Overlay = @()) {
  Invoke-Services @Overlay up -d --no-build
  Invoke-Docker compose -f local/docker-compose.gateway.yml start
  Wait-AllReady
  Wait-Until 'gateway login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
}

function Get-AdminToken {
  $script:AdminToken = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL 'http://127.0.0.1:8080'; $script:TokenIssued = Get-Date
}

# Cutover steps 1 to 4.
function Invoke-Drain {
  Invoke-Docker compose -f local/docker-compose.gateway.yml stop
  Wait-OutboxDrained
  Invoke-Services stop user-service course-service appointment-service test-service
  Wait-QueuesEmpty 'preferences.q.user-events','payment.q.enrollment-events'
  Invoke-Services stop payment-service
  Wait-QueuesEmpty $AllQueues
}

if (-not $FromRollback4) {
Step 'new release up: seed opt-outs through the gateway'
Start-Release
Set-OptOut 's1' $ids.s1 'APPOINTMENT_REMINDER'
Set-OptOut 's2' $ids.s2 'TEST_REMINDER'
Show-OptOuts

Step 'enrollment through the gateway (payment-service consumer)'
$admin = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL
$course = Api Post '/api/v1/courses' $admin @{ title = 'Rehearsal'; description = 'Rehearsal'; courseType = 'THEORY'; durationHours = 1; price = 100 }
$batch = Api Post '/api/v1/batches' $admin @{ courseId = $course.id; instructorId = $ids.i1; startDate = '2030-01-01'; endDate = '2030-02-01'; capacity = 5 }
Api Post '/api/v1/enrollments' $admin @{ studentId = $ids.s1; batchId = $batch.id } | Out-Null
Start-Sleep -Seconds 15
"invoices after enrollment: $(Invoke-Psql 'payment' 'select count(*) from invoices')"
Show-ConsumerFailures 'payment-service'
Show-ConsumerFailures 'notification-service'

Step 'rollback 1: token and drain'
Get-AdminToken
Invoke-Drain
Step 'rollback 2: final snapshot and comparison'
"published=$((Invoke-Snapshot).published)"
Wait-QueuesEmpty $AllQueues
Compare-State $true
'runbook stops here; steps 3 to 5 below are image and startup mechanics on disposable data only'

}
Step 'rollback 3-4: pause, restore kept images'
Invoke-Services stop notification-service notification-preference-service
foreach ($s in 'notification-service','notification-preference-service') {
  Invoke-Docker image inspect "dpp/${s}:pre-dpp28" | Out-Null
  Invoke-Docker tag "dpp/${s}:pre-dpp28" "dpp/${s}:latest"
}
Invoke-Services -f local/docker-compose.rollback.yml up -d --no-build --force-recreate notification-service notification-preference-service
Wait-ServiceReady 8085 'preferences' '1.1.0'
Wait-ServiceReady 8086 'notification' '3.0.0'
Show-Images
Step 'rollback 5: comparison without revisions'
Compare-State $false
Show-OptOuts

Step 'old release running again: one more opt-out through the gateway'
Start-Release -Overlay '-f','local/docker-compose.rollback.yml'
Show-Images
Set-OptOut 's2' $ids.s2 'APPOINTMENT_REMINDER'
Show-OptOuts

Step 'roll forward: drain, pause, advance revisions, restore new images'
Get-AdminToken
Invoke-Drain
Invoke-Services stop notification-service notification-preference-service
Wait-QueuesEmpty $AllQueues
Invoke-Psql 'preferences' 'UPDATE notification_preferences SET revision = revision + 1'
foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:dpp28" "dpp/${s}:latest" }

Step 'cutover 6-10 again'
Invoke-Services up -d --no-build --force-recreate notification-preference-service
Wait-ServiceReady 8085 'preferences' '1.1.0'
"published=$((Invoke-Snapshot).published)"
Wait-QueuesEmpty $DomainQueues
Invoke-Services up -d --no-build --force-recreate notification-service
Wait-ServiceReady 8086 'notification' '3.0.0'
Wait-QueuesEmpty 'notif.q.preference-updates'
Show-Images
Compare-State $true
Show-OptOuts
Show-ConsumerFailures 'notification-service'
