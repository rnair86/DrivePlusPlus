# Disposable volumes, old (pre-DPP-28) notification and preference images, seeded users and opt-outs.
. .\local\rehearsal\common.ps1

Step 'stop application services and gateway on the normal data (containers only)'
Invoke-Docker compose -f local/docker-compose.gateway.yml stop
Invoke-Docker compose -f local/docker-compose.services.yml stop

Step 'switch infrastructure to disposable rehearsal volumes'
Invoke-Docker compose -f local/docker-compose.infrastructure.yml -f local/rehearsal/docker-compose.isolated.yml up -d
Wait-Until 'postgres databases' { docker exec dpp_postgres psql -U postgres -h 127.0.0.1 -d preferences -At -c 'select 1' 2>$null }
Wait-Until 'rabbitmq queues' { try { (Get-QueueDepth).Name -contains 'notif.q.preference-updates' } catch { $false } } 90
"volumes: $((docker inspect --format '{{range .Mounts}}{{.Name}} {{end}}' dpp_postgres dpp_rabbitmq) -join ' ')"

Step 'start all services with the old notification and preference images'
foreach ($s in 'notification-service','notification-preference-service') { Invoke-Docker tag "dpp/${s}:old-release" "dpp/${s}:latest" }
Invoke-Docker compose -f local/docker-compose.services.yml up -d --no-build --force-recreate
Invoke-Docker compose -f local/docker-compose.gateway.yml up -d
Wait-AllReady
Show-Images
foreach ($db in 'identity','preferences','notification') { "$db flyway: $(Invoke-Psql $db 'select string_agg(version, '','' order by installed_rank) from flyway_schema_history')" }

# Private copy of every preference.updated event, to replay a legacy message after the cutover.
# $env:REHEARSAL_RABBIT_AUTH is 'user:password' of the local broker.
$mgmt = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes($env:REHEARSAL_RABBIT_AUTH)) }
Invoke-RestMethod -Method Put -Headers $mgmt -ContentType application/json -Uri 'http://127.0.0.1:15672/api/queues/%2F/rehearsal.capture' -Body '{"durable":true}' | Out-Null
Invoke-RestMethod -Method Post -Headers $mgmt -ContentType application/json -Uri 'http://127.0.0.1:15672/api/bindings/%2F/e/dpp.events/q/rehearsal.capture' -Body '{"routing_key":"preference.updated"}' | Out-Null

Step 'register users through the gateway'
Wait-Until 'admin login' { try { Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL } catch { $false } }
$admin = Login $env:DPP_BOOTSTRAP_ADMIN_EMAIL
$ids = @{}
foreach ($name in 's1','s2') {
  $ids[$name] = (Api Post '/api/v1/students' $admin @{ email = "$name@rehearsal.test"; password = $env:REHEARSAL_PASSWORD; firstName = $name; lastName = 'Rehearsal' }).userId
}
$ids.i1 = (Api Post '/api/v1/instructors' $admin @{ email = 'i1@rehearsal.test'; password = $env:REHEARSAL_PASSWORD; firstName = 'i1'; lastName = 'Rehearsal'; yearsExperience = 3; specialties = @() }).userId
$ids | ConvertTo-Json | Set-Content $IdsFile
Wait-Until 'seeded preferences' { [int](Invoke-Psql 'preferences' 'select count(*) from notification_preferences') -eq 16 }
Wait-Until 'welcome notifications' { [int](Invoke-Psql 'notification' 'select count(*) from notification_log') -ge 3 }
"preference rows: $(Invoke-Psql 'preferences' 'select count(*) from notification_preferences') (7 per student, 2 per instructor)"
"welcome log: $((Invoke-Psql 'notification' 'select event_type || '':'' || status || '':'' || count(*) from notification_log group by 1, status order by 1') -join ' ')"

Step 'opt-outs on the old release'
$s1 = Login 's1@rehearsal.test'
$s2 = Login 's2@rehearsal.test'
Api Put "/api/v1/users/$($ids.s1)/preferences/PAYMENT_RECEIVED/EMAIL" $s1 @{ enabled = $false } | Out-Null
Api Put "/api/v1/users/$($ids.s1)/preferences/APPOINTMENT_REMINDER/EMAIL" $s1 @{ enabled = $true } | Out-Null
Api Put "/api/v1/users/$($ids.s1)/preferences/APPOINTMENT_REMINDER/EMAIL" $s1 @{ enabled = $false } | Out-Null
Wait-QueuesEmpty 'notif.q.preference-updates'
"s1 PAYMENT_RECEIVED notification on old release: $(Send-PaymentNotification $admin $ids.s1)"
"s2 PAYMENT_RECEIVED notification on old release: $(Send-PaymentNotification $admin $ids.s2)"

Step 'lose one opt-out event on purpose (disposable data): source has it, cache does not'
Invoke-Docker compose -f local/docker-compose.services.yml stop notification-service
Api Put "/api/v1/users/$($ids.s2)/preferences/TEST_REMINDER/EMAIL" $s2 @{ enabled = $false } | Out-Null
Wait-Until 'event queued' { (Get-QueueDepth | Where-Object Name -eq 'notif.q.preference-updates').Ready -eq 1 }
Invoke-Docker exec dpp_rabbitmq rabbitmqctl -q purge_queue notif.q.preference-updates
Invoke-Docker compose -f local/docker-compose.services.yml start notification-service
Wait-AllReady 8086
"source opt-outs: $((Invoke-Psql 'preferences' 'select left(user_id::text,8) || ''/'' || event_type from notification_preferences where not enabled order by 1') -join ' ')"
"cache  opt-outs: $((Invoke-Psql 'notification' 'select left(user_id::text,8) || ''/'' || event_type from preference_cache where not enabled order by 1') -join ' ')"
