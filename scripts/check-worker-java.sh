#!/usr/bin/env bash
# Worker Java: verify (testes + JaCoCo >= 75%) e smoke do fat jar em fixture sintética.
# Usado pelo gate local e pelo job `backend` do CI (mesmo check obrigatório).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/workers/java"

./mvnw -B -q verify

tmp="$(mktemp -d "${TMPDIR:-/tmp}/mirante-worker-java.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
fixture="src/test/resources/fixtures/spring-demo"
jar="target/mirante-java-worker.jar"

java -jar "$jar" --root "$fixture" --output "$tmp/facts-1.json"
java -jar "$jar" --root "$fixture" --output "$tmp/facts-2.json"
cmp -s "$tmp/facts-1.json" "$tmp/facts-2.json"

if java -jar "$jar" --root "$tmp/missing" --output "$tmp/should-not-exist.json" >/dev/null 2>&1; then
  echo "worker deveria falhar com raiz inexistente" >&2
  exit 1
fi
if [ -e "$tmp/should-not-exist.json" ]; then
  echo "worker não deveria escrever saída em falha de raiz" >&2
  exit 1
fi

python3 - "$tmp/facts-1.json" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as handle:
    facts = json.load(handle)
assert facts["factsVersion"] == "v0"
assert facts["workerId"] == "java-analyzer"
assert facts["language"] == "java"
assert facts["nodes"] and facts["edges"]
assert facts["httpCalls"] == []
print(
    f"    fat jar determinístico ok: {len(facts['nodes'])} nós, "
    f"{len(facts['edges'])} relações, {len(facts['diagnostics'])} diagnósticos"
)
PY
