# RabbitMQ node identity

RabbitMQ stores its data in `mnesia/rabbit@<hostname>`. The compose file now fixes the hostname to `dpp-rabbitmq`, so a recreated container finds the same queues and messages.

## Existing volume: do this before the first `up`

A broker created earlier uses its container ID as hostname. The first `docker compose up` with the fixed hostname recreates it as a **different, empty node**. The old directory stays on the volume, but its queues and messages are not visible, and the new hostname does not recover them.

**Do not delete the volume or any `rabbit@...` directory**, and do not run `docker compose down -v`. Services can be restarted freely; they are a separate compose project.

Choose one, in PowerShell 7 from the repository root, while the old container still exists.

**A. Keep the old identity** (nothing is lost, no drain):

```powershell
$node = docker inspect --format '{{.Config.Hostname}}' dpp_rabbitmq
if (-not $node) { throw 'No dpp_rabbitmq container to read the hostname from.' }
Add-Content local/.env "RABBITMQ_HOSTNAME=$node"
docker compose -f local/docker-compose.infrastructure.yml config | Select-String "hostname: .?$node"   # must print a line
```

`local/.env` is per machine and per checkout. Every checkout that starts the infrastructure needs the same line, or it switches the node.

**B. Drain, then move to `dpp-rabbitmq`:** keep the consumers running, stop whatever publishes (gateway and producing services), and pass this gate. It throws while any queue holds a message:

```powershell
. .\local\preference-revision-helpers.ps1
Wait-QueuesEmpty (Get-QueueDepth).Name
```

Only after it passes, run `docker compose -f local/docker-compose.infrastructure.yml up -d`. The new node imports users, exchanges, queues and bindings from `definitions.json`; anything added by hand does not carry over.

## Container already removed

List the node directories without starting a broker. The newest is the likely one, but directory times are only a hint. Use option A with that name and check the queues; if they are not what you expect, try another name. Delete none of them.

```powershell
docker run --rm -v local_rabbitmq_data:/data:ro --entrypoint ls rabbitmq:4-management -lt /data/mnesia
```
