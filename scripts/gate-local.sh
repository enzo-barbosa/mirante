#!/usr/bin/env bash
# Gate local obrigatório antes de cada PR (docs/processo.md § Qualidade e DoD).
# Cobre: contratos JSON, backend (Maven verify) e frontend (lint, testes, build).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

echo "==> Contratos: JSON válido"
for f in contracts/schemas/model/v0/*.json; do
  [ -e "$f" ] || { echo "nenhum schema encontrado em contracts/schemas/model/v0" >&2; exit 1; }
  node -e "JSON.parse(require('fs').readFileSync(process.argv[1], 'utf8'))" "$f"
done
echo "    ok"

echo "==> Backend: ./mvnw verify"
(cd backend && ./mvnw -q verify)

echo "==> Frontend: lint, testes e build"
cd frontend
if [ ! -d node_modules ] || [ package-lock.json -nt node_modules/.package-lock.json ]; then
  npm ci --no-audit --no-fund
fi
npm run lint
npm test
npm run build

echo "Gate local verde."
