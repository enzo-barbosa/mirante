#!/usr/bin/env bash
# Gate local obrigatório antes de cada PR (docs/processo.md § CI e proteção da main).
# Roda os mesmos scripts/check-* usados pelos jobs do CI; o CI é o gate remoto.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

echo "==> [1/6] Contratos e configuração"
./scripts/check-contracts.sh

echo "==> [2/6] Documentação"
node scripts/check-docs.mjs

echo "==> [3/6] Worker Java"
./scripts/check-worker-java.sh

echo "==> [4/6] Worker TypeScript"
./scripts/check-worker-ts.sh

echo "==> [5/6] Backend"
./scripts/check-backend.sh

echo "==> [6/6] Frontend"
if [ ! -d frontend/node_modules ] || [ frontend/package-lock.json -nt frontend/node_modules/.package-lock.json ]; then
  (cd frontend && npm ci --no-audit --no-fund)
fi
./scripts/check-frontend.sh

echo "Gate local verde."
