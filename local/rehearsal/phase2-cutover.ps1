# The merged runbook, "Before the window" and cutover steps 1-10, run as written.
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
$script:AdminToken = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL 'http://127.0.0.1:8080'; $script:TokenIssued = Get-Date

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
Wait-ServiceReady 8085 'preferences' '1.1.0'
'preference service ready, flyway 1.1.0'
Step '7: snapshot'
Wait-AllReady 8085
"published=$((Invoke-Snapshot).published); queued=$((Get-QueueDepth | Where-Object Name -eq 'notif.q.preference-updates').Ready)"
Step '8: domain queue gate'; Wait-QueuesEmpty $DomainQueues; 'domain queues empty'
Step '9: new notification service'
Invoke-Services up -d --no-build --force-recreate notification-service
Wait-ServiceReady 8086 'notification' '3.0.0'
Wait-QueuesEmpty 'notif.q.preference-updates'
'notification service ready, flyway 3.0.0, preference queue empty'
Show-Images
Step '10: verify source against cache'
try {
  Assert-SameDigest (Get-StateDigest 'preferences' 'notification_preferences') (Get-StateDigest 'notification' 'preference_cache')
  'DIGESTS EQUAL'
} catch { "VERIFICATION FAILED (do not resume): $($_.Exception.Message)" }
"source rows=$(Invoke-Psql 'preferences' 'select count(*) from notification_preferences') cache rows=$(Invoke-Psql 'notification' 'select count(*) from preference_cache')"
docker logs dpp_local_services-notification-service-1 2>&1 | Select-String 'SRMSG00200: The method (\S+) has thrown an exception: java.lang.ClassCastException: class (\S+)' | ForEach-Object { "$($_.Matches[0].Groups[1].Value -replace 'org\.rnair\.driveplusplus\.','') <- $($_.Matches[0].Groups[2].Value)" } | Group-Object | ForEach-Object { "new release: $($_.Count) x $($_.Name)" }
