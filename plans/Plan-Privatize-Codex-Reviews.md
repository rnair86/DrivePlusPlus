# Privatize Codex Reviews

## Brief Description

Move each service's Codex review into `docs/private/` and make that directory available for other local documentation.

## Implementation Strategy

Add a repository-wide Git ignore rule for `docs/private/` directories. Move each `codex-review/` folder intact under its service's `docs/private/` and update existing local references to the new paths.

## Impacted Services

Appointment, course, notification preference, notification, payment, test, and user service documentation. The repository ignore rules, `docs/tasks/DPP-2-Tasks.md`, and the original review plan also need updates.

## Architecture Justification

A single Git ignore rule applies the same directory convention across services. Keeping the `codex-review/` folder groups the reviews within the private documentation directory.

## Risk Assessment

Moved files can break review links. Compare file hashes before and after the move, check local references, and confirm Git ignores the new locations while allowing regular service docs to be tracked.

## Execution Checklist

- [x] Inventory service review folders, references, and tracked status.
- [x] Add the ignore rule for private documentation.
- [x] Move each review folder and update local references.
- [x] Verify file contents, links, and Git ignore behavior.
