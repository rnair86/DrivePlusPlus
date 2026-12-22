#!/usr/bin/env bash
# Run from the proof directory against ./clone, a disposable fresh clone. Leaves its fixtures there.
set -u
proof="$PWD"
out="$PWD/run4"
cd clone4/frontend

: > "$out/ac1-gates.log"
for c in "install --frozen-lockfile" gen:api lint typecheck test build; do
  pnpm $c >> "$out/ac1-gates.log" 2>&1
  echo "### pnpm $c -> exit $?" | tee -a "$out/ac1-gates.log"
done
echo "### git status after gates: [$(git status --porcelain)]" | tee -a "$out/ac1-gates.log"

: > "$out/ac3-dates.log"
for z in Pacific/Kiritimati Pacific/Pago_Pago Asia/Kolkata America/New_York; do
  (cd office && node "$(cygpath -m "$proof/ac3.mjs")" $z) 2>&1 | tee -a "$out/ac3-dates.log"
done
(cd office && node "$(cygpath -m "$proof/ac3.mjs")" Asia/Kolkata Europe/London) 2>&1 | tee -a "$out/ac3-dates.log"

mkdir -p office/src/features/students/model office/src/features/a/ui
echo "import 'react'" > office/src/features/students/model/bad.ts
echo "import '@/features/b/api'" > office/src/features/a/ui/bad.tsx
(cd office && pnpm exec eslint src/features) > "$out/ac2-lint-violations.log" 2>&1
echo "### eslint with violations -> exit $?" >> "$out/ac2-lint-violations.log"
pnpm lint > /dev/null 2>&1
echo "### pnpm lint with violations -> exit $?" >> "$out/ac2-lint-violations.log"
cat "$out/ac2-lint-violations.log"

node -e 'const fs=require("fs");const p="../contracts/openapi/user-service.json";const d=JSON.parse(fs.readFileSync(p));d.components.schemas.ProblemDetail.properties.probe={type:"string"};fs.writeFileSync(p,JSON.stringify(d,null,2))'
pnpm gen:api > /dev/null 2>&1
echo "after editing a contract, git status of generated types:" > "$out/ac4-drift.log"
git status --porcelain office/src/shared/api/generated >> "$out/ac4-drift.log"
cat "$out/ac4-drift.log"
