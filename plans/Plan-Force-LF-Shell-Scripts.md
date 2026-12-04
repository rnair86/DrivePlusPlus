# Plan-Force-LF-Shell-Scripts

## Brief Description

Force LF line endings for shell scripts so the local Postgres container initialises on Windows. Add Git attribute rules so `*.sh` files and `gradlew` are always checked out with LF. Move the misplaced gitignore-style patterns out of `.gitattributes` into `.gitignore`. Add a short note to the root `README.md` about recreating the Postgres volume if it was first created while the init script had CRLF endings.

## Implementation Strategy

1. Inspect the current `.gitattributes` and `.gitignore` at the repo root, and confirm the checkout state of `local/db-bootstrap/init.sh` and `gradlew` with `git ls-files --eol`.
2. Check whether any tracked `src/**/build/` folder exists with `git ls-files | grep "/src/.*/build/"` to decide if the `!**/src/**/build/` pattern is needed anywhere.
3. Rewrite `.gitattributes` to hold only attribute rules: `*.sh text eol=lf` and `gradlew text eol=lf`.
4. For each gitignore-style pattern currently in `.gitattributes` with no equivalent in `.gitignore`, append it to `.gitignore`. Existing `.gitignore` coverage: `.gradle`, `build`, `.kotlin`, `*.pem` (with exception for the public key), `.idea`, `.worktrees/`.
5. Run `git add --renormalize .` and review `git status` and `git diff --stat` to confirm only the intended files change. If renormalize touches many files, stop and report instead of committing.
6. Refresh the two scripts in the working tree by deleting `local/db-bootstrap/init.sh` and `gradlew` and running `git checkout -- local/db-bootstrap/init.sh gradlew`, then verify `git ls-files --eol` shows `w/lf` for both and the negative-pattern warning is gone.
7. Add a two-sentence note to the root `README.md` (no `local/README.md` exists) explaining that a volume first created with CRLF endings must be removed with `docker compose -f local/docker-compose.infrastructure.yml down -v` before starting again.
8. Verify with a throwaway Postgres container (`dpp51_pgtest`, no published port, no named volume) that the init script runs: container log contains `Multiple databases created` and all seven databases exist. Also show the CRLF failure first using a temp copy for before/after proof. Remove only the throwaway container afterwards. Never touch `dpp_postgres`, `dpp_rabbitmq`, `local_pgdata` or `local_rabbitmq_data`.
9. Commit with a Conventional Commits message ending in `Co-Authored-By: Muse Spark <noreply@meta.com>` and push the branch.

## Impacted Services

- `.gitattributes` at the repository root (rewrite to attribute rules only).
- `.gitignore` at the repository root (add missing ignore patterns).
- `local/db-bootstrap/init.sh` and `gradlew` (line-ending normalisation on checkout only, no content change).
- Root `README.md` (two-sentence operational note).
- `plans/Plan-Force-LF-Shell-Scripts.md` (this plan file, committed with the work).
- No service code, no database schema, no API, no Helm chart changes.

## Architecture Justification

Git attributes are the standard mechanism for pinning line endings per path, and they travel with the repo so every clone behaves the same without changing anyone's `core.autocrlf`. Keeping ignore patterns in `.gitignore` and attribute rules in `.gitattributes` matches Git's documented purpose for each file and removes the negative-pattern warning. A throwaway container verifies the init script against a fresh empty volume without disturbing the shared `dpp_postgres` container and volumes another agent is using.

## Risk Assessment

- `git add --renormalize .` could rewrite unrelated files if the repo has other line-ending drift. Mitigation: inspect `git diff --stat` before committing; stop and report if many files change.
- Another agent is using the shared local Postgres (`dpp_postgres`, `local_pgdata`) and RabbitMQ. Mitigation: never run `down -v`, never stop or remove those containers or volumes; verify only with a throwaway container with a unique name and no published port.
- CRLF proof copy must not leak into the repo. Mitigation: create it under `$env:TEMP`, never under the checkout.
- Gradle build artifacts or IDE files could show as untracked if an ignore pattern is missed. Mitigation: compare pattern lists line by line and check `git status` after the change.

## Execution Checklist

- [x] Create this plan file before making changes
- [x] Confirm base is origin/main at af11775 and branch chore/DPP-51-force-lf-shell-scripts is checked out
- [x] Record current `.gitattributes`, `.gitignore`, and `git ls-files --eol` state
- [x] Check for tracked `src/**/build/` folders
- [x] Rewrite `.gitattributes` with only `*.sh text eol=lf`, `gradlew text eol=lf`, and `.githooks/* text eol=lf`
- [x] Add missing ignore patterns to `.gitignore`
- [x] Run `git add --renormalize .` and review what it changes
- [x] Refresh `init.sh` and `gradlew` from Git and verify `w/lf` for both
- [x] Confirm the negative-pattern warning no longer appears
- [x] Add the two-sentence volume note to root `README.md`
- [x] Verify init with throwaway Postgres containers (CRLF failure proof plus LF success proof)
- [x] Confirm `git status` shows no stray untracked build, IDE or log files
- [x] Commit with Conventional Commits message plus Co-Authored-By line
- [x] Push the branch to origin
- [x] Add `.githooks/* text eol=lf` rule, refresh `.githooks/pre-commit` working copy, verify `w/lf` without content change
- [x] Rewrite README note: check `w/lf` first with refresh command, then Postgres-only volume reset
- [x] Re-run `git add --renormalize .` on the final state and confirm it stages nothing unintended

Renormalize re-run result: stages only `.gitattributes` (1 added line) and `README.md` (rewritten note); no other files touched and no gitattributes warning.
