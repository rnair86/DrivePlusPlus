# Reorganize Design Docs

## Brief Description

Move the initial design folder and the main system design document under the root `docs/` directory.

## Implementation Strategy

Move `design/` to `docs/init-designs/` and the root system design document to `docs/system-design/`. Update the link in `AGENTS.md` and the relative links in the service plans.

## Impacted Services

The four design documents, `AGENTS.md`, and the plans for appointment, course, notification preference, notification, payment, and test services.

## Architecture Justification

The two requested folders give the initial design material and the main system design document consistent locations under `docs/`.

## Risk Assessment

Old paths can break existing links. Check affected references and compare file hashes after the moves.

## Execution Checklist

- [x] Inventory the design documents and incoming references.
- [x] Move the initial designs and system design document.
- [x] Update the affected links in the repository.
- [x] Verify locations, contents, and links.
