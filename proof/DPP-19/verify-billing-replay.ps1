# DPP-19 gate check: enroll through the real course outbox relay, verify payment-service creates
# exactly one invoice, then replay the same relayed event (reset published_at) and verify still one.
# Run from the worktree root. Local docker stack must be up. Output is the proof log.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

function Psql([string]$Db, [string]$Sql) {
  docker exec dpp_postgres psql -U postgres -d $Db -t -A -c $Sql
}

"=== building course-service image from this worktree ==="
$ErrorActionPreference = 'Continue'
& .\gradlew.bat :course-service:quarkusBuild -x test
if ($LASTEXITCODE -ne 0) { throw "quarkusBuild failed" }
docker compose -f local/docker-compose.services.yml build course-service
if ($LASTEXITCODE -ne 0) { throw "docker build failed" }
$env:COURSE_OUTBOX_RELAY_ENABLED = 'true'
docker compose -f local/docker-compose.services.yml up -d --force-recreate course-service
if ($LASTEXITCODE -ne 0) { throw "docker up failed" }
$ErrorActionPreference = 'Stop'

"=== waiting for course-service readiness ==="
$deadline = (Get-Date).AddSeconds(180)
while ($true) {
  $code = curl.exe -s -o NUL -w "%{http_code}" --max-time 3 http://127.0.0.1:8081/q/health/ready
  if ($code -eq '200') { break }
  if ((Get-Date) -gt $deadline) { throw "course-service not ready" }
  Start-Sleep -Seconds 2
}
"course-service ready"

$env:DPP19_PRIVATE_KEY = 'D:\Projects\DrivePlusPlus\user-service\src\main\resources\privateKey.pem'
$adminToken = python -c "import os,time,uuid,base64,json; from cryptography.hazmat.primitives.asymmetric import padding; from cryptography.hazmat.primitives import hashes,serialization; k=serialization.load_pem_private_key(open(os.environ['DPP19_PRIVATE_KEY'],'rb').read(),None); enc=lambda b: base64.urlsafe_b64encode(b).rstrip(b'=').decode(); h=enc(json.dumps({'alg':'RS256','typ':'JWT'},separators=(',',':')).encode()); p=enc(json.dumps({'iss':'user-service','sub':str(uuid.uuid4()),'groups':['ADMIN'],'iat':int(time.time()),'exp':int(time.time())+3600},separators=(',',':')).encode()); s=enc(k.sign(f'{h}.{p}'.encode(),padding.PKCS1v15(),hashes.SHA256())); print(f'{h}.{p}.{s}')"
if (-not $adminToken) { throw "token mint failed" }
$headers = @{ Authorization = "Bearer $adminToken" }
$studentId = [guid]::NewGuid()
$instructorId = [guid]::NewGuid()

"=== create course, batch, enroll student $studentId ==="
$course = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/api/v1/courses' -Headers $headers -ContentType application/json -Body (@{ title = 'DPP19 Gate'; description = 'gate check'; courseType = 'THEORY'; durationHours = 12; price = 150.00 } | ConvertTo-Json)
$batch = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/api/v1/batches' -Headers $headers -ContentType application/json -Body (@{ courseId = $course.id; instructorId = $instructorId; startDate = '2026-11-02'; endDate = '2026-12-11'; capacity = 8 } | ConvertTo-Json)
$enrollment = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8081/api/v1/enrollments' -Headers $headers -ContentType application/json -Body (@{ studentId = $studentId; batchId = $batch.id } | ConvertTo-Json)
"enrollment=$($enrollment.id) batch=$($batch.id) course=$($course.id)"

"=== wait for invoice from relayed enrollment event ==="
$deadline = (Get-Date).AddSeconds(90)
$count = 0
while ((Get-Date) -lt $deadline) {
  $count = [int](Psql 'payment' "SELECT count(*) FROM invoices WHERE enrollment_id = '$($enrollment.id)'")
  if ($count -ge 1) { break }
  Start-Sleep -Seconds 2
}
"invoice count after relay: $count"
$eventId = Psql 'course' "SELECT event_id FROM outbox_events WHERE payload->>'enrollmentId' = '$($enrollment.id)' AND event_type = 'course.enrollment.created'"
"relayed event_id: $eventId published_at: $(Psql 'course' "SELECT coalesce(published_at::text,'NULL') FROM outbox_events WHERE event_id = '$eventId'")"

"=== replay: reset published_at so the relay republishes the same event_id ==="
Psql 'course' "UPDATE outbox_events SET published_at = NULL, attempts = 0 WHERE event_id = '$eventId'" | Out-Null
Start-Sleep -Seconds 8
"published_at after replay: $(Psql 'course' "SELECT coalesce(published_at::text,'NULL') FROM outbox_events WHERE event_id = '$eventId'")"
$countAfter = [int](Psql 'payment' "SELECT count(*) FROM invoices WHERE enrollment_id = '$($enrollment.id)'")
"invoice count after replay: $countAfter"
if ($count -ne 1 -or $countAfter -ne 1) { throw "GATE FAILED: expected exactly 1 invoice before and after replay" }
"GATE PASS: exactly one invoice before and after replay of $($eventId)"
