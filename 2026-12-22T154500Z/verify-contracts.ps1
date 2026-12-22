$ErrorActionPreference = 'Stop'
$root = $env:DPP_ROOT
$optional = @(
  'user-service|/api/v1/students|page','user-service|/api/v1/students|q','user-service|/api/v1/students|size',
  'user-service|/api/v1/instructors|page','user-service|/api/v1/instructors|size',
  'course-service|/api/v1/courses|activeOnly','course-service|/api/v1/courses|type','course-service|/api/v1/courses|page','course-service|/api/v1/courses|size',
  'course-service|/api/v1/batches|courseId','course-service|/api/v1/batches|instructorId','course-service|/api/v1/batches|status','course-service|/api/v1/batches|page','course-service|/api/v1/batches|size',
  'appointment-service|/api/v1/appointments|studentId','appointment-service|/api/v1/appointments|instructorId','appointment-service|/api/v1/appointments|from','appointment-service|/api/v1/appointments|to',
  'notification-service|/api/v1/notifications|userId','notification-service|/api/v1/notifications|eventType','notification-service|/api/v1/notifications|from','notification-service|/api/v1/notifications|to'
)
$required = @(
  'appointment-service|/api/v1/availability|instructorId',
  'course-service|/api/v1/enrollments|studentId',
  'payment-service|/api/v1/invoices|studentId',
  'test-service|/api/v1/tests|studentId'
)
function Get-QueryParams([string]$file, [string]$path, [string]$name) {
  $j = Get-Content "$root/contracts/openapi/$file.json" -Raw | ConvertFrom-Json -AsHashtable
  $op = $j.paths[$path]['get']
  $op.parameters | Where-Object { $_.in -eq 'query' -and $_.name -eq $name } | Select-Object -First 1
}
$failed = 0
foreach ($item in $optional) {
  $file,$path,$name = $item -split '\|'
  $p = Get-QueryParams $file $path $name
  if ($null -eq $p) { Write-Output "FAIL missing $file $path $name"; $failed++; continue }
  if ($p.required -eq $true) { Write-Output "FAIL optional marked required: $file $path $name"; $failed++ }
  else { Write-Output "PASS optional: $file $path $name" }
}
foreach ($item in $required) {
  $file,$path,$name = $item -split '\|'
  $p = Get-QueryParams $file $path $name
  if ($null -eq $p) { Write-Output "FAIL missing $file $path $name"; $failed++; continue }
  if ($p.required -ne $true) { Write-Output "FAIL required not marked required: $file $path $name"; $failed++ }
  else { Write-Output "PASS required: $file $path $name" }
}
Write-Output "SUMMARY optional_checked=$($optional.Count) required_checked=$($required.Count) failures=$failed"
exit $failed
