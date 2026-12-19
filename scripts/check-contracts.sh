#!/usr/bin/env bash
# Contratos executáveis: JSON Schemas válidos e docker-compose configurável.
# Usado pelo gate local e pelo job `contracts` do CI.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

echo "==> Contratos: JSON válido"
found=0
while IFS= read -r f; do
  python3 -c "import json,sys; json.load(open(sys.argv[1], encoding='utf-8'))" "$f"
  found=$((found + 1))
done < <(find contracts/schemas -type f -name '*.json' | sort)
if [ "$found" -eq 0 ]; then
  echo "nenhum schema encontrado em contracts/schemas" >&2
  exit 1
fi
echo "    $found schema(s) ok"

echo "==> Infra: docker compose config"
docker compose --env-file .env.example config -q
echo "    ok"
