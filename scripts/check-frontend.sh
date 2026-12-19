#!/usr/bin/env bash
# Frontend: lint + testes + build (Node 24). Assume dependências instaladas (npm ci).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/frontend"

if [ ! -d node_modules ]; then
  echo "node_modules ausente: rode (cd frontend && npm ci) antes." >&2
  exit 1
fi

npm run lint
npm test
npm run build
