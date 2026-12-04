# Move Epic Task List

## Brief Description

Move the DPP-2 task list into `docs/tasks/` and name it after its Jira epic.

## Implementation Strategy

Use the epic key recorded in the task list to name the destination `docs/tasks/DPP-2-Tasks.md`. Rebase relative service review links and update references in the existing plans.

## Impacted Services

The root task list, three plan documents, and links to reviews for all seven services.

## Architecture Justification

An epic key identifies the task list, and `docs/tasks/` gives epic task lists a consistent location.

## Risk Assessment

Changing the task list's directory can break relative links. Verify that every review link resolves and each plan points to the new document.

## Execution Checklist

- [x] Confirm the Jira epic key and find existing references and relative links.
- [x] Move the task list and rebase its review links.
- [x] Update the three plans that reference the task list.
- [x] Verify the new path and all local link targets.
