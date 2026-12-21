$ErrorActionPreference = "Stop"
$baseUrl = "http://localhost:8080"
$proofDir = "C:\Users\rohit\.gemini\antigravity-cli\brain\5165673f-698e-4ce2-8c27-32a6b032a792\scratch\proof\DPP-62\2026-12-21T150800Z"
New-Item -ItemType Directory -Force -Path $proofDir | Out-Null

$testId = [guid]::NewGuid().ToString()
$email = "proof-$testId@example.com"
$password = "ProofPass123!"
$hash = bun -e "console.log(await Bun.password.hash('$password', { algorithm: 'bcrypt', cost: 10 }))"
$hash = $hash.Trim() -replace '^\$2b\$', '$2a$'

function Redact-Cookie([string]$header) {
    if (-not $header) { return "" }
    return ($header -replace 'dpp_refresh=[^;]+', 'dpp_refresh=<REDACTED>')
}

function Invoke-RawPost([string]$url, [string]$body = "", [hashtable]$headers = @{}) {
    $curlArgs = @("-sS", "-i", "-X", "POST")
    foreach ($k in $headers.Keys) {
        $curlArgs += @("-H", "$k`: $($headers[$k])")
    }
    if ($body) {
        $curlArgs += @("-H", "Content-Type: application/json", "-d", $body)
    }
    $curlArgs += $url
    return (& curl.exe @curlArgs) -join "`n"
}

function Get-Status([string]$raw) {
    if ($raw -match 'HTTP/\S+\s+(\d{3})') { return [int]$Matches[1] }
    return -1
}

function Get-Header([string]$raw, [string]$name) {
    foreach ($line in ($raw -split "`n")) {
        if ($line -match "^${name}:\s*(.+)$") { return $Matches[1].Trim() }
    }
    return $null
}

function Get-CookieValue([string]$raw) {
    $sc = Get-Header $raw "Set-Cookie"
    if ($sc -and $sc -match 'dpp_refresh=([^;]*)') { return $Matches[1] }
    return $null
}

function Get-Body([string]$raw) {
    $parts = $raw -split "`r?`n`r?`n", 2
    if ($parts.Length -eq 2) { return $parts[1].Trim() }
    return ""
}

$results = [System.Collections.Generic.List[string]]::new()

try {
    docker exec dpp_postgres psql -U identity -d identity -v ON_ERROR_STOP=1 -c "INSERT INTO user_accounts (id, email, password_hash, role, status) VALUES ('$testId', '$email', '$hash', 'ADMIN', 'ACTIVE');" | Out-Null

    # 1. Login (active)
    $loginRaw = Invoke-RawPost "$baseUrl/api/v1/auth/login" ('{"email":"' + $email + '","password":"' + $password + '"}')
    $loginStatus = Get-Status $loginRaw
    $loginCache = Get-Header $loginRaw "Cache-Control"
    $loginCookieHeader = Get-Header $loginRaw "Set-Cookie"
    $cookie1 = Get-CookieValue $loginRaw
    $token1 = (Get-Body $loginRaw | ConvertFrom-Json).token
    $results.Add("login_active status=$loginStatus cacheControl=$loginCache setCookie=$(Redact-Cookie $loginCookieHeader)")
    if ($loginStatus -ne 200 -or $loginCache -ne "no-store" -or -not $cookie1) {
        Write-Output "LOGIN DEBUG: status=$loginStatus cache=$loginCache hasCookie=$([bool]$cookie1) body=$(Get-Body $loginRaw)"
        throw "Active login failed"
    }

    # 2. Protected route with access token
    $protStatus = (& curl.exe -sS -o NUL -w "%{http_code}" -H "Authorization: Bearer $token1" "$baseUrl/api/v1/students")
    $results.Add("protected_route_with_login_token status=$protStatus")
    if ($protStatus -ne "200") { throw "Protected route failed: $protStatus" }

    # 3. Wrong password
    $badRaw = Invoke-RawPost "$baseUrl/api/v1/auth/login" ('{"email":"' + $email + '","password":"wrong"}')
    $badStatus = Get-Status $badRaw
    $badCookie = Get-Header $badRaw "Set-Cookie"
    $results.Add("login_wrong_password status=$badStatus hasSetCookie=$([bool]$badCookie) body=$(Get-Body $badRaw)")
    if ($badStatus -ne 422 -or $badCookie) { throw "Wrong password check failed" }

    # 4. Missing CSRF on refresh and logout
    $csrfRefresh = Get-Status (Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ Cookie = "dpp_refresh=$cookie1" })
    $csrfLogout = Get-Status (Invoke-RawPost "$baseUrl/api/v1/auth/logout" "" @{ Cookie = "dpp_refresh=$cookie1" })
    $results.Add("missing_csrf refreshStatus=$csrfRefresh logoutStatus=$csrfLogout")
    if ($csrfRefresh -ne 403 -or $csrfLogout -ne 403) { throw "CSRF check failed" }

    # 5. Refresh rotation
    $ref1Raw = Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$cookie1" }
    $ref1Status = Get-Status $ref1Raw
    $ref1Cache = Get-Header $ref1Raw "Cache-Control"
    $cookie2 = Get-CookieValue $ref1Raw
    $token2 = (Get-Body $ref1Raw | ConvertFrom-Json).token
    $results.Add("refresh_valid status=$ref1Status cacheControl=$ref1Cache cookieChanged=$($cookie1 -ne $cookie2) setCookie=$(Redact-Cookie (Get-Header $ref1Raw 'Set-Cookie'))")
    if ($ref1Status -ne 200 -or $ref1Cache -ne "no-store" -or $cookie1 -eq $cookie2) { throw "Refresh rotation failed" }

    # 6. Replay old cookie -> 401 and revokes newest cookie2
    $replayRaw = Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$cookie1" }
    $afterReplayRaw = Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$cookie2" }
    $results.Add("replay_old status=$(Get-Status $replayRaw) setCookie=$(Redact-Cookie (Get-Header $replayRaw 'Set-Cookie')) body=$(Get-Body $replayRaw)")
    $results.Add("newest_after_replay status=$(Get-Status $afterReplayRaw) setCookie=$(Redact-Cookie (Get-Header $afterReplayRaw 'Set-Cookie'))")
    if ((Get-Status $replayRaw) -ne 401 -or (Get-Status $afterReplayRaw) -ne 401) { throw "Replay revocation failed" }

    # 7. Missing and unknown cookie on refresh
    $missRaw = Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1" }
    $unkRaw = Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=unknown-token" }
    $sameBody = (Get-Body $missRaw) -eq (Get-Body $unkRaw) -and (Get-Body $missRaw) -eq (Get-Body $replayRaw)
    $results.Add("missing_unknown_refresh missingStatus=$(Get-Status $missRaw) unknownStatus=$(Get-Status $unkRaw) identicalProblemDetail=$sameBody")
    if (-not $sameBody) { throw "ProblemDetail mismatch" }

    # 8. Separate sign-ins + logout isolation
    $s1 = Get-CookieValue (Invoke-RawPost "$baseUrl/api/v1/auth/login" ('{"email":"' + $email + '","password":"' + $password + '"}'))
    $s2 = Get-CookieValue (Invoke-RawPost "$baseUrl/api/v1/auth/login" ('{"email":"' + $email + '","password":"' + $password + '"}'))
    $loRaw = Invoke-RawPost "$baseUrl/api/v1/auth/logout" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$s1" }
    $loNoCookie = Invoke-RawPost "$baseUrl/api/v1/auth/logout" "" @{ "X-DPP-CSRF" = "1" }
    $s1After = Get-Status (Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$s1" })
    $s2After = Get-Status (Invoke-RawPost "$baseUrl/api/v1/auth/refresh" "" @{ "X-DPP-CSRF" = "1"; Cookie = "dpp_refresh=$s2" })
    $results.Add("logout_isolation logoutStatus=$(Get-Status $loRaw) logoutNoCookie=$(Get-Status $loNoCookie) session1AfterLogout=$s1After session2AfterLogout=$s2After")
    if ((Get-Status $loRaw) -ne 204 -or (Get-Status $loNoCookie) -ne 204 -or $s1After -ne 401 -or $s2After -ne 200) { throw "Logout isolation failed" }

    # 9. DB check: token hashes only (no raw tokens)
    $dbCheck = docker exec dpp_postgres psql -U identity -d identity -t -A -c "SELECT count(*), count(*) FILTER (WHERE length(token_hash) = 64) FROM refresh_tokens WHERE user_id = '$testId';"
    $results.Add("db_token_hash_check rows_and_64char=$dbCheck")

    $results | Tee-Object -FilePath "$proofDir\live-http-verification.log"
    Write-Output "LIVE VERIFICATION PASSED"
}
finally {
    docker exec dpp_postgres psql -U identity -d identity -c "DELETE FROM refresh_tokens WHERE user_id = '$testId'; DELETE FROM user_accounts WHERE id = '$testId';" | Out-Null
}
