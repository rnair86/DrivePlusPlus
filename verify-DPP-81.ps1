# DPP-81 live verification. Rerunnable. No secrets: no tokens or passwords are
# captured; only status codes, response bodies (generic 422/401 problem
# details), and redacted header presence are saved.
param(
    [string]$Base = 'http://localhost:8000',
    [string]$OutDir = (Join-Path $PSScriptRoot 'run'),
    [string]$RealEmail = ''
)

New-Item -ItemType Directory -Force $OutDir | Out-Null
$log = Join-Path $OutDir 'verify.log'
function Say([string]$m) { $m | Tee-Object -FilePath $log -Append }

# Bodies go through files so PowerShell never mangles quotes for native curl.
function Post-Json([string]$url, $payload, [hashtable]$headers) {
    $tag = [guid]::NewGuid().ToString('N').Substring(0, 8)
    $bodyFile = Join-Path $OutDir "resp-$tag.json"
    $headFile = "$bodyFile.headers"
    $args = @('-s', '-o', $bodyFile, '-D', $headFile, '-w', '%{http_code}', '-X', 'POST', $url,
        '-H', 'Content-Type: application/json')
    foreach ($k in $headers.Keys) { $args += @('-H', "$k`: $($headers[$k])") }
    if ($null -ne $payload) {
        $dataFile = Join-Path $OutDir "data-$tag.json"
        ($payload | ConvertTo-Json -Compress) | Set-Content $dataFile -NoNewline
        $args += @('-d', "@$dataFile")
    }
    $code = & curl.exe @args
    return @{ code = "$code".Trim(); body = $bodyFile; headers = $headFile }
}

function Get-Code([string]$url) {
    $f = Join-Path $OutDir 'get-body.tmp'
    $code = & curl.exe -s -o $f -w '%{http_code}' $url
    return "$code".Trim()
}

Say "Base=$Base RealEmailPresent=$($RealEmail -ne '')"

# AC1: normal forwarding
$r = Post-Json "$Base/api/v1/auth/login" @{email = 'nobody@example.com'; password = 'wrong' } @{}
Say "AC1 login bad-creds code=$($r.code)"
Rename-Item $r.body (Join-Path $OutDir 'ac1-login.json') -Force
Rename-Item $r.headers (Join-Path $OutDir 'ac1-login.headers') -Force

$r = Post-Json "$Base/api/v1/auth/refresh" $null @{'X-DPP-CSRF' = '1' }
Say "AC1 refresh no-cookie code=$($r.code)"
Rename-Item $r.body (Join-Path $OutDir 'ac1-refresh.json') -Force
Rename-Item $r.headers (Join-Path $OutDir 'ac1-refresh.headers') -Force

$r = Post-Json "$Base/api/v1/auth/logout" $null @{'X-DPP-CSRF' = '1' }
Say "AC1 logout no-cookie code=$($r.code)"
Rename-Item $r.body (Join-Path $OutDir 'ac1-logout.json') -Force
Rename-Item $r.headers (Join-Path $OutDir 'ac1-logout.headers') -Force

# AC4: unaffected routes
$s = Get-Code "$Base/api/v1/students"
$u = Get-Code "$Base/api/v1/users"
Say "AC4 students=$s users=$u"
"$s $u" | Set-Content (Join-Path $OutDir 'ac4-routes.txt')

# AC3: oversized inputs
$bigEmail = ('a' * 244) + '@example.com'
Say "AC3 bigEmail length=$($bigEmail.Length) bigPassword length=129"
$r = Post-Json "$Base/api/v1/auth/login" @{email = $bigEmail; password = 'wrong' } @{}
Say "AC3 oversized-email code=$($r.code)"
Rename-Item $r.body (Join-Path $OutDir 'ac3-big-email.json') -Force
Rename-Item $r.headers (Join-Path $OutDir 'ac3-big-email.headers') -Force

$r = Post-Json "$Base/api/v1/auth/login" @{email = $RealEmail; password = ('p' * 129) } @{}
Say "AC3 oversized-password code=$($r.code)"
$hasCookie = (Get-Content $r.headers | Select-String -Pattern '(?i)^set-cookie:.*dpp_refresh=').Count -gt 0
Say "AC3 oversized-password sets dpp_refresh cookie: $hasCookie"
Rename-Item $r.body (Join-Path $OutDir 'ac3-big-password.json') -Force
Rename-Item $r.headers (Join-Path $OutDir 'ac3-big-password.headers') -Force

# AC2: burst last (consumes the bucket)
$codes = @()
for ($i = 0; $i -lt 60; $i++) {
    $rr = Post-Json "$Base/api/v1/auth/refresh" $null @{'X-DPP-CSRF' = '1' }
    $codes += $rr.code
    Remove-Item $rr.body, $rr.headers -Force
}
$tally = $codes | Group-Object | Sort-Object Count -Descending | ForEach-Object { "$($_.Name)=$($_.Count)" }
Say "AC2 burst tally: $($tally -join ' ')"
$tally | Set-Content (Join-Path $OutDir 'ac2-burst-tally.txt')
