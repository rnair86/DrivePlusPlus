#!/usr/bin/env bash
# Boots every built service jar on a spare port, probes the five reads, stops each by PID.
set -u
WT=/d/Projects/DrivePlusPlus/.worktrees/DPP-84-quarkus-security-upgrade
P=<home>/AppData/Local/Temp/dpp84-proof
K=$(mktemp -d)
openssl genrsa -out "$K/priv.pem" 2048 2>/dev/null
openssl rsa -in "$K/priv.pem" -pubout -out "$K/pub.pem" 2>/dev/null
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
now=$(date +%s)
head=$(printf '{"alg":"RS256","typ":"JWT"}' | b64)
body=$(printf '{"iss":"user-service","sub":"11111111-1111-1111-1111-111111111111","iat":%d,"exp":%d}' "$now" $((now + 900)) | b64)
TOKEN="$head.$body.$(printf '%s.%s' "$head" "$body" | openssl dgst -sha256 -sign "$K/priv.pem" | b64)"
PUB="file:///$(cygpath -m "$K/pub.pem")"
ID=22222222-2222-2222-2222-222222222222
export SCHOOL_TIME_ZONE=America/New_York NOTIFICATION_SERVICE_CREDENTIAL=local-notification-credential

start() { # service port extra-args...
  local svc=$1 port=$2
  shift 2
  (cd "$WT/$svc" && exec java -Dquarkus.http.port="$port" -Ddpp.outbox.relay.enabled=false \
    -Ddpp.outbox.cleanup.enabled=false -Dquarkus.scheduler.enabled=false -Dquarkus.otel.sdk.disabled=true \
    -Dquarkus.smallrye-openapi.store-schema-directory= -Dmp.jwt.verify.publickey.location="$PUB" "$@" \
    -jar build/quarkus-app/quarkus-run.jar >"$P/boot-$svc-$port.log" 2>&1) &
  PID=$!
  for _ in $(seq 1 60); do
    grep -qE 'Listening on|Failed to start' "$P/boot-$svc-$port.log" && break
    sleep 1
  done
}
stop() { kill "$PID" 2>/dev/null; wait "$PID" 2>/dev/null; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
probe() { # port path
  printf 'anonymous %s  signed-in %s  %s\n' "$(code "http://localhost:$1$2")" \
    "$(code -H "Authorization: Bearer $TOKEN" "http://localhost:$1$2")" "$2"
}

echo "== startup on built jars"
port=18080
for svc in user-service course-service appointment-service test-service payment-service notification-service notification-preference-service; do
  start "$svc" "$port"
  line=$(grep -m1 -oE '[a-z-]+ [^ ]+ on JVM \(powered by Quarkus [0-9.]+\) started in [0-9.]+s' "$P/boot-$svc-$port.log")
  echo "${line:-$svc DID NOT START, see boot-$svc-$port.log}"
  stop
  port=$((port + 1))
done

for policy in authenticated permit; do
  echo "== /api/* path policy: $policy"
  start course-service 18091 -Dquarkus.http.auth.permission.api.policy=$policy
  for path in /api/v1/courses "/api/v1/courses/$ID" /api/v1/batches "/api/v1/batches/$ID/sessions"; do probe 18091 "$path"; done
  stop
  start appointment-service 18092 -Dquarkus.http.auth.permission.api.policy=$policy
  probe 18092 "/api/v1/availability?instructorId=$ID"
  stop
done
rm "$K/priv.pem" "$K/pub.pem"
rmdir "$K"
