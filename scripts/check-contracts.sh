#!/usr/bin/env bash
# Contratos executáveis: JSON Schemas válidos e docker-compose configurável.
# Usado pelo gate local e pelo job `contracts` do CI.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

echo "==> Contratos: JSON válido"
found=0
for f in contracts/schemas/model/v0/*.json; do
  [ -e "$f" ] || {
    echo "nenhum schema encontrado em contracts/schemas/model/v0" >&2
    exit 1
  }
  python3 -c "import json,sys; json.load(open(sys.argv[1], encoding='utf-8'))" "$f"
  found=$((found + 1))
done
echo "    $found schema(s) ok"

echo "==> Infra: docker compose config"
docker compose --env-file .env.example config -q
echo "    ok"
