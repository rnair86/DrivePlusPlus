#requires -Version 7.0
# Rollback and roll-forward per the runbook, on the disposable volumes, after phase 2 resumed the stack.
. .\local\rehearsal\common.ps1
$ids = Get-Content $IdsFile | ConvertFrom-Json

function Start-Release([string[]]$Overlay = @()) {
  Invoke-Services @Overlay up -d --no-build
  Invoke-Docker compose -f local/docker-compose.gateway.yml start
  Wait-AllReady
  Wait-Until 'gateway login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
}

function Get-AdminToken {
  $script:AdminToken = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL 'http://127.0.0.1:11080'; $script:TokenIssued = Get-Date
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

function Send-BothPayments {
  $admin = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL
  "s1 (opted out) PAYMENT_RECEIVED: $(Send-PaymentNotification $admin $ids.s1)"
  "s2 PAYMENT_RECEIVED: $(Send-PaymentNotification $admin $ids.s2)"
}

Step 'rollback 1: loopback overlay, token and drain'
Start-Release
Set-Preference 's2' $ids.s2 'APPOINTMENT_REMINDER' $false
Get-AdminToken
Invoke-Drain
Step 'rollback 2: final snapshot and comparison'
"published=$((Invoke-Snapshot).published)"
Wait-QueuesEmpty $AllQueues
$result = Compare-State; $result
if ($result -notlike 'DIGESTS EQUAL*') { throw 'Do not roll back on a mismatch.' }
Show-OptOuts

Step 'rollback 3-4: pause, restore kept images'
Invoke-Services stop notification-service notification-preference-service
foreach ($s in 'notification-service','notification-preference-service') {
  Invoke-Docker image inspect "dpp/${s}:pre-dpp28" | Out-Null
  Invoke-Docker tag "dpp/${s}:pre-dpp28" "dpp/${s}:latest"
}
Invoke-Services -f local/docker-compose.rollback.yml up -d --no-build --force-recreate notification-service notification-preference-service
Wait-ServiceReady 11085 'preferences' '1.1.0'
Wait-ServiceReady 11086 'notification' '3.0.0'
Show-Images
Step 'rollback 5: comparison without revisions'
Compare-State $false
Wait-QueuesEmpty $AllQueues

Step 'rollback 6: resume on the old release'
Invoke-Docker compose -f local/docker-compose.services.yml -f local/docker-compose.rollback.yml up -d --no-build
Invoke-Docker compose -f local/docker-compose.gateway.yml start
Wait-AllReady
Wait-Until 'gateway login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
Show-Images
Set-Preference 's2' $ids.s2 'TEST_SCHEDULED' $false
Wait-Until 'old consumer applied the opt-out' { (Get-CacheRow $ids.s2 'TEST_SCHEDULED') -like 'false*' }
Send-BothPayments
Show-OptOuts
Compare-State $false
Show-ConsumerFailures

Step 'roll forward: drain, pause, advance revisions, restore new images'
Start-Release -Overlay '-f','local/docker-compose.rollback.yml'
Get-AdminToken
Invoke-Drain
Invoke-Services stop notification-service notification-preference-service
Wait-QueuesEmpty $AllQueues
Invoke-Psql 'preferences' 'UPDATE notification_preferences SET revision = revision + 1'
foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:dpp28" "dpp/${s}:latest" }

Step 'cutover 6-10 again'
Invoke-Services up -d --no-build --force-recreate notification-preference-service
Wait-ServiceReady 11085 'preferences' '1.1.0'
"published=$((Invoke-Snapshot).published)"
Wait-QueuesEmpty $DomainQueues
Invoke-Services up -d --no-build --force-recreate notification-service
Wait-ServiceReady 11086 'notification' '3.0.0'
Wait-QueuesEmpty 'notif.q.preference-updates'
Show-Images
$result = Compare-State; $result
if ($result -notlike 'DIGESTS EQUAL*') { throw 'Do not resume.' }
Show-OptOuts

Step 'cutover 11: resume'
Invoke-Docker compose -f local/docker-compose.services.yml up -d --no-build
Invoke-Docker compose -f local/docker-compose.gateway.yml start
Wait-AllReady
Wait-Until 'gateway login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
Send-BothPayments
Wait-QueuesEmpty $AllQueues
Show-ConsumerFailures
Show-Images

Step 'appointment and test events through the gateway'
$admin = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL
# 2030-01-07 is a Monday.
Api Post '/api/v1/availability' $admin @{ instructorId = $ids.i1; dayOfWeek = 'MONDAY'; startTime = '08:00'; endTime = '18:00' } | Out-Null
Api Post '/api/v1/appointments' $admin @{ studentId = $ids.s2; instructorId = $ids.i1; startAt = '2030-01-07T10:00:00Z'; endAt = '2030-01-07T11:00:00Z' } | Out-Null
Api Post '/api/v1/tests' $admin @{ studentId = $ids.s2; testType = 'MOCK_THEORY'; scheduledAt = '2030-01-08T10:00:00Z' } | Out-Null
Wait-Until 'appointment and test notifications' { (Get-LogCount $ids.s2 'APPOINTMENT_CREATED') -ge 1 -and (Get-LogCount $ids.i1 'APPOINTMENT_CREATED') -ge 1 -and (Get-LogCount $ids.s2 'TEST_SCHEDULED') -ge 1 }
"notification log: $((Invoke-Psql 'notification' 'select event_type || '':'' || status || '':'' || count(*) from notification_log group by event_type, status order by 1') -join ' ')"
Wait-QueuesEmpty $AllQueues
Show-ConsumerFailures
