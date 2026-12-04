# Plan: Upgrade Traefik to 3.7.16

## Brief Description

Move the local gateway image from `traefik:v3.5` to `traefik:v3.7.16`, the current 3.7 release. Routes, ports, and the file provider stay as they are.

## Implementation Strategy

`local/docker-compose.gateway.yml` is the only pin. Change the image tag, then recreate `dpp_traefik`. `local/traefik/dynamic.yml` uses PathPrefix and PathRegexp on the file provider. Those rules are unchanged between 3.5 and 3.7.

Confirm the running version with `traefik version`, then call one routed API path and the dashboard.

## Impacted Services

- `local/docker-compose.gateway.yml`
- Container `dpp_traefik` (ports 8000 and 8088)

## Architecture Justification

The compose file already pins a minor tag. Pinning the current patch keeps the upgrade explicit. `v3.7` points at the same image today and would move on the next pull.

## Risk Assessment

A file-provider route that 3.7 rejects would take the gateway down while the service ports 8080-8086 stay up. Recreate only the gateway container. Existing service containers are not rebuilt.

## Execution Checklist

- [x] Set the image to `traefik:v3.7.16`.
- [x] Recreate the gateway container.
- [x] Confirm the process reports version 3.7.16.
- [x] Confirm a routed API call and the dashboard still respond.
