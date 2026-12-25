#requires -Version 7.0
# The runbook, "Before the window" and cutover steps 1-11, run as written, then checks on the resumed stack.
# Substitution: Get-Credential (interactive) is replaced by the rehearsal password.
. .\local\rehearsal\common.ps1

Step 'before 1: build the release fast-jars'
.\gradlew.bat :notification-service:quarkusBuild :notification-preference-service:quarkusBuild -x test -q
Assert-Native 'gradle quarkusBuild'
Step 'before 2: loopback overlay'
Invoke-Services up -d --no-build
Assert-LoopbackOnly (Get-ServicePortLines)
'loopback only: ok'
Wait-AllReady
Step 'before 3: keep the running images by ID'
foreach ($s in 'notification-service','notification-preference-service') {
  if (Invoke-Docker images -q "dpp/${s}:pre-dpp28") { throw "dpp/${s}:pre-dpp28 already exists; do not overwrite the rollback target" }
  $cid = (Invoke-Services ps -q $s)
  if (-not $cid) { throw "$s is not running; nothing to keep" }
  $id = (Invoke-Docker inspect --format '{{.Image}}' $cid)
  Invoke-Docker tag $id "dpp/${s}:pre-dpp28"
}
Step 'before 4: build and tag the new images'
Invoke-Services build notification-service notification-preference-service
foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:latest" "dpp/${s}:dpp28" }
Show-Images
Step 'before 5: ADMIN token on the direct port'
$script:AdminToken = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL 'http://127.0.0.1:11080'; $script:TokenIssued = Get-Date

Step '1: block user traffic'; Invoke-Docker compose -f local/docker-compose.gateway.yml stop
Step '2: drain identity outbox, stop leaf producers'
Wait-OutboxDrained
Invoke-Services stop user-service course-service appointment-service test-service
Step '3: drain registrations and enrollments, stop payment'
Wait-QueuesEmpty 'preferences.q.user-events','payment.q.enrollment-events'
Invoke-Services stop payment-service
Step '4: drain delivery queues'; Wait-QueuesEmpty $AllQueues
Step '5: pause'
Invoke-Services stop notification-service notification-preference-service
Wait-QueuesEmpty $AllQueues
Step '6: new preference service'
Invoke-Services up -d --no-build --force-recreate notification-preference-service
Wait-ServiceReady 11085 'preferences' '1.1.0'
'preference service ready, flyway 1.1.0'
Step '7: snapshot'
Wait-AllReady 11085
"published=$((Invoke-Snapshot).published); queued=$((Get-QueueDepth | Where-Object Name -eq 'notif.q.preference-updates').Ready)"
Step '8: domain queue gate'; Wait-QueuesEmpty $DomainQueues; 'domain queues empty'
Step '9: new notification service'
Invoke-Services up -d --no-build --force-recreate notification-service
Wait-ServiceReady 11086 'notification' '3.0.0'
Wait-QueuesEmpty 'notif.q.preference-updates'
'notification service ready, flyway 3.0.0, preference queue empty'
Show-Images
$ids = Get-Content $IdsFile | ConvertFrom-Json
Step '10: verify source against cache'
$result = Compare-State; $result
if ($result -notlike 'DIGESTS EQUAL*') { throw 'Do not resume.' }
Show-OptOuts

Step 'replay a legacy event (revision absent) captured on the old release'
$captured = Invoke-Management Post 'queues/%2F/rehearsal.capture/get' @{ count = 50; ackmode = 'ack_requeue_true'; encoding = 'auto' }
$legacy = $captured | Where-Object { $m = ($_.payload | ConvertFrom-Json).payload; $m.userId -eq $ids.s1 -and $m.eventType -eq 'APPOINTMENT_REMINDER' -and $m.enabled -and $null -eq $m.revision } | Select-Object -First 1
if (-not $legacy) { throw 'No legacy opt-in event was captured.' }
"legacy payload says enabled=true; cache before: $(Get-CacheRow $ids.s1 'APPOINTMENT_REMINDER')"
$sent = Invoke-Management Post 'exchanges/%2F/dpp.events/publish' @{ routing_key = 'preference.updated'; payload = $legacy.payload; payload_encoding = 'string'; properties = @{ content_type = 'application/json' } }
"replayed routed=$($sent.routed)"
Wait-QueuesEmpty 'notif.q.preference-updates'
"cache after: $(Get-CacheRow $ids.s1 'APPOINTMENT_REMINDER')"

Step 'repeat the bootstrap snapshot'
"published=$((Invoke-Snapshot).published)"
Wait-QueuesEmpty 'notif.q.preference-updates'
Compare-State
Show-OptOuts

Step 'rollback target guard on a repeat of before-the-window step 3'
foreach ($s in 'notification-service','notification-preference-service') {
  try {
    if (Invoke-Docker images -q "dpp/${s}:pre-dpp28") { throw "dpp/${s}:pre-dpp28 already exists; do not overwrite the rollback target" }
    "guard did not trip for $s"
  } catch { "guard: $($_.Exception.Message)" }
}

Step '11: resume'
Invoke-Docker compose -f local/docker-compose.services.yml up -d --no-build
Invoke-Docker compose -f local/docker-compose.gateway.yml start
Wait-AllReady
Wait-Until 'gateway login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
$admin = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL

Step 'delivery outcomes on the resumed stack'
"s1 (opted out) PAYMENT_RECEIVED: $(Send-PaymentNotification $admin $ids.s1)"
"s2 PAYMENT_RECEIVED: $(Send-PaymentNotification $admin $ids.s2)"

Step 'registration after resume'
$s3 = (Api Post '/api/v1/students' $admin @{ email = 's3@rehearsal.test'; password = $env:REHEARSAL_PASSWORD; firstName = 's3'; lastName = 'Rehearsal' }).userId
Wait-Until 's3 preferences and welcome' { [int](Invoke-Psql 'preferences' "select count(*) from notification_preferences where user_id = '$s3'") -eq 7 -and (Get-LogCount $s3 'STUDENT_REGISTERED') -eq 1 }
"s3 preference rows: 7; STUDENT_REGISTERED log rows: $(Get-LogCount $s3 'STUDENT_REGISTERED')"

Step 'enrollment creates an invoice'
$course = Api Post '/api/v1/courses' $admin @{ title = 'Rehearsal'; description = 'Rehearsal'; courseType = 'THEORY'; durationHours = 1; price = 249.99 }
$batch = Api Post '/api/v1/batches' $admin @{ courseId = $course.id; instructorId = $ids.i1; startDate = '2030-01-01'; endDate = '2030-02-01'; capacity = 5 }
$enrollment = Api Post '/api/v1/enrollments' $admin @{ studentId = $s3; batchId = $batch.id }
Wait-Until 'invoice' { [int](Invoke-Psql 'payment' "select count(*) from invoices where enrollment_id = '$($enrollment.id)'") -eq 1 }
"invoice: $(Invoke-Psql 'payment' "select amount || ' ' || status from invoices where enrollment_id = '$($enrollment.id)'")"

Step 'preference re-enable and cross-user authorization'
Set-Preference 's1' $ids.s1 'PAYMENT_RECEIVED' $true
Wait-Until 're-enable in cache' { (Get-CacheRow $ids.s1 'PAYMENT_RECEIVED') -like 'true*' }
"s1 re-enabled: cache $(Get-CacheRow $ids.s1 'PAYMENT_RECEIVED'); PAYMENT_RECEIVED now: $(Send-PaymentNotification $admin $ids.s1)"
Set-Preference 's1' $ids.s1 'PAYMENT_RECEIVED' $false
Wait-Until 'opt-out in cache' { (Get-CacheRow $ids.s1 'PAYMENT_RECEIVED') -like 'false*' }
$s2 = Login 's2@rehearsal.test'
"s2 reading s1 preferences: $(Get-Status Get "/api/v1/users/$($ids.s1)/preferences" $s2)"
"s2 writing s1 preference: $((Invoke-WebRequest -Method Put "$Gateway/api/v1/users/$($ids.s1)/preferences/PAYMENT_RECEIVED/EMAIL" -Headers @{ Authorization = "Bearer $s2" } -ContentType application/json -Body '{"enabled":true}' -SkipHttpErrorCheck).StatusCode)"
"s2 registering a student: $((Invoke-WebRequest -Method Post "$Gateway/api/v1/students" -Headers @{ Authorization = "Bearer $s2" } -ContentType application/json -Body '{"email":"x@rehearsal.test","password":"x-password-123","firstName":"x","lastName":"y"}' -SkipHttpErrorCheck).StatusCode)"
Wait-QueuesEmpty $AllQueues
Show-ConsumerFailures
Show-Images
