#!/usr/bin/env bash
# Worker TypeScript: build, testes/cobertura (>=75% linhas) e smoke determinístico do CLI em fixture.
# Usado pelo gate local e pelo job `backend` do CI (mesmo check obrigatório).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/workers/ts"

if [ ! -d node_modules ] || [ package-lock.json -nt node_modules/.package-lock.json ]; then
  npm ci --no-audit --no-fund
fi

npm run build
npm test

tmp="$(mktemp -d "${TMPDIR:-/tmp}/mirante-worker-ts.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
fixture="fixtures/app-snapshot"
cli="dist/cli.js"

node "$cli" --root "$fixture" --output "$tmp/facts-1.json"
node "$cli" --root "$fixture" --output "$tmp/facts-2.json"
cmp -s "$tmp/facts-1.json" "$tmp/facts-2.json"

if node "$cli" --root "$tmp/missing" --output "$tmp/should-not-exist.json" >/dev/null 2>&1; then
  echo "worker TS deveria falhar com raiz inexistente" >&2
  exit 1
fi
if [ -e "$tmp/should-not-exist.json" ]; then
  echo "worker TS não deveria escrever saída em falha de raiz" >&2
  exit 1
fi

python3 - "$tmp/facts-1.json" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as handle:
    facts = json.load(handle)
assert facts["factsVersion"] == "v0"
assert facts["workerId"] == "ts-analyzer"
assert facts["language"] == "typescript"
assert facts["nodes"] and facts["edges"] and facts["httpCalls"]
assert facts["diagnostics"] and facts["coverage"]["metrics"]["http_calls"] > 0
print(
    f"    worker TS determinístico ok: {len(facts['nodes'])} nós, "
    f"{len(facts['edges'])} relações, {len(facts['httpCalls'])} chamadas HTTP, "
    f"{len(facts['diagnostics'])} diagnósticos"
)
PY
