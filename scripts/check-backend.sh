#!/usr/bin/env bash
# Backend: build + testes via Maven Wrapper (Java 21). Usado pelo gate local e pelo job `backend`.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
jar="${APP_WORKER_JAVA_JAR:-$ROOT/workers/java/target/mirante-java-worker.jar}"
if [ ! -f "$jar" ]; then
  echo "Worker Java jar ausente em $jar; rode ./scripts/check-worker-java.sh antes do backend." >&2
  exit 1
fi
ts_cli="${APP_WORKER_TS_CLI:-$ROOT/workers/ts/dist/cli.js}"
if [ ! -f "$ts_cli" ]; then
  echo "Worker TypeScript CLI ausente em $ts_cli; rode ./scripts/check-worker-ts.sh antes do backend." >&2
  exit 1
fi
cd "$ROOT/backend"

./mvnw -B -q verify
