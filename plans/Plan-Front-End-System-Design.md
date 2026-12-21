# Plan: Front-end system design

## Brief Description

Document the front end of Drive Plus Plus: frameworks, libraries, design style, architecture, delivery phases, repository layout and backend integration. Documentation only; no application or service code changes.

## Implementation Strategy

- Record the decisions agreed with the user, with the options considered and their trade-offs.
- Build the operation matrix from the resource classes, not from memory.
- Check library versions against the npm registry and examples against current documentation.
- Fold in the findings of an adversarial Codex review of the plan.

## Impacted Services

No code or database changes. Documents:

- `docs/system-design/front-end-system-design.md` (new)
- `GLOSSARY.md` (new)
- `docs/adr/0001` to `0003` (new)
- `docs/superpowers/specs/2026-12-20-front-end-design.md` (updated)
- `docs/system-design/driving-school-system-design.md` (link added)

The design lists future changes to all seven services and Traefik, none made here.

## Architecture Justification

One system design document is the source of truth; ADRs record only the decisions that are hard to reverse and link back to it. The implementers are mostly free models, so the document favours exact versions, short examples and checkable rules over prose.

## Risk Assessment

- Library versions move quickly; the document dates them.
- Examples are checked against documentation but not compiled, because no front-end project exists yet.
- Response shapes come from source code; services were not running, so serialized JSON is unverified.
- Backend gaps may be incomplete; each phase re-checks its matrix rows before work starts.

## Execution Checklist

- [x] Create the worktree and this plan
- [x] Check current versions and APIs
- [x] Read the resource classes, roles and ownership checks
- [x] Write the system design
- [x] Write the glossary and ADRs
- [x] Update the two existing documents
- [x] Verify endpoints, versions and links
- [x] Codex adversarial review of the written documents

## Review Notes

Two Codex adversarial reviews (gpt-6.2-sol, medium): one of the plan, one of the documents. All findings from the second were applied; refusing student enrolment moved from phase 6 to phase 1. The fixes were not re-reviewed.
