#!/usr/bin/env bash
# Usage: ADMIN_USER_NAME=.. ADMIN_PASSWORD=.. probe.sh [base-url]
set -euo pipefail
base=${1:-http://localhost:8000}
token=$(curl -sf "$base/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$ADMIN_USER_NAME\",\"password\":\"$ADMIN_PASSWORD\"}" |
  python -c 'import json,sys; print(json.load(sys.stdin)["token"])')
for path in courses batches students instructors; do
  for query in "" "?size=100" "?size=101" "?size=0" "?page=-1"; do
    body=$(curl -s -w '\n%{http_code}' -H "Authorization: Bearer $token" "$base/api/v1/$path$query")
    printf '%s' "$body" | python -c '
import json,sys
raw, code = sys.stdin.read().rsplit("\n", 1)
data = json.loads(raw) if raw.startswith("{") else {}
keep = ("type", "detail") if "type" in data else ("page", "size", "totalElements")
print("GET /api/v1/'"$path$query"' ->", code, json.dumps({k: data[k] for k in keep if k in data}))'
  done
done
echo "anonymous GET /api/v1/batches?size=101 -> $(curl -s -o /dev/null -w '%{http_code}' "$base/api/v1/batches?size=101")"
for path in students courses; do
  echo "GET /api/v1/$path?page=2147483647&size=100 -> $(curl -s -w ' %{http_code}' -H "Authorization: Bearer $token" "$base/api/v1/$path?page=2147483647&size=100")"
done
