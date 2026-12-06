#requires -Version 7.0
# Proves the RabbitMQ node identity behaviour on a disposable broker. Run from the repository root after a service
# build (for the AMQP client jar), with $env:REHEARSAL_RABBIT_AUTH = 'user:password' from definitions.json.
# $env:PROOF_RUN keeps the volumes of separate runs apart; nothing here touches dpp_rabbitmq or its volume.
$ErrorActionPreference = 'Stop'
if (-not $env:REHEARSAL_RABBIT_AUTH -or -not $env:PROOF_RUN) { throw 'Set REHEARSAL_RABBIT_AUTH and PROOF_RUN.' }
$lib = 'notification-service/build/quarkus-app/lib/main'
$classpath = @(Get-ChildItem "$lib/com.rabbitmq.amqp-client-*.jar", "$lib/org.slf4j.slf4j-api-*.jar" | ForEach-Object FullName) -join [IO.Path]::PathSeparator

# The compose file as it was before the fixed hostname, to reproduce the defect and create an "old" volume.
$old = Join-Path ([IO.Path]::GetTempPath()) "dpp-infrastructure-before-hostname-$env:PROOF_RUN.yml"
git show 4e29b7a:local/docker-compose.infrastructure.yml | Set-Content $old

function Start-Broker([string]$File, [string]$Hostname) {
  $env:RABBITMQ_HOSTNAME = $Hostname
  docker compose -p dpp_broker_proof --project-directory local -f $File -f local/rehearsal/docker-compose.broker-proof.yml up -d --force-recreate rabbitmq *> $null
  if ($LASTEXITCODE -ne 0) { throw 'compose up failed' }
  $env:RABBITMQ_HOSTNAME = $null
  # Wait on the log, not on docker exec: a CLI run as root during first boot creates a root-owned Erlang cookie
  # that the server cannot read.
  $deadline = (Get-Date).AddSeconds(90)
  while (-not (docker logs dpp_rabbitmq_proof 2>&1 | Select-String 'Server startup complete')) {
    if ((Get-Date) -gt $deadline) { throw 'broker did not start' }
    Start-Sleep -Seconds 3
  }
  $script:Node = docker exec dpp_rabbitmq_proof rabbitmqctl -q eval 'node().'
  "  container $((docker inspect --format '{{.Id}}' dpp_rabbitmq_proof).Substring(0, 12)) node $script:Node"
}

function Invoke-Proof {
  java -cp $classpath local/rehearsal/BrokerIdentityProof.java @args
  if ($LASTEXITCODE -ne 0) { throw 'proof client failed' }
}

function Get-NodeDirectories {
  "  directories: $((docker exec dpp_rabbitmq_proof sh -c 'ls /var/lib/rabbitmq/mnesia | grep -vE "(feature_flags|plugins-expand|pid)$"') -join ' ')"
}

$new = 'local/docker-compose.infrastructure.yml'
$event = '{"eventId":"3f1c9a52-0000-4000-8000-000000000001","eventType":"preference.updated","payload":{"enabled":false}}'

"== 1 old compose file: publish, then force-recreate (the defect)"
$env:PROOF_VOLUME = "dpp_broker_proof_old_$env:PROOF_RUN"
Start-Broker $old ''
$oldHost = $script:Node -replace "^'?rabbit@|'$"
Invoke-Proof publish old-volume-message $event
Invoke-Proof read
Start-Broker $old ''
Invoke-Proof read
Get-NodeDirectories

"== 2 new compose file with the default hostname on that old volume: recovers nothing"
Start-Broker $new ''
Invoke-Proof read
Get-NodeDirectories

"== 3 new compose file keeping the old identity (RABBITMQ_HOSTNAME=$oldHost), recreated twice"
Start-Broker $new $oldHost
Invoke-Proof read
Start-Broker $new $oldHost
Invoke-Proof read

"== 4 new compose file on a fresh volume: publish, then force-recreate twice"
$env:PROOF_VOLUME = "dpp_broker_proof_new_$env:PROOF_RUN"
Start-Broker $new ''
Invoke-Proof publish fresh-volume-message $event
Start-Broker $new ''
Invoke-Proof read
Start-Broker $new ''
Invoke-Proof read
Get-NodeDirectories

"== remove the proof container and network; the proof volumes are kept"
docker compose -p dpp_broker_proof --project-directory local -f $new -f local/rehearsal/docker-compose.broker-proof.yml down *> $null
"  down exit $LASTEXITCODE"
