#!/usr/bin/env bash
# Avaliação real opt-in da IA (fora do gate/CI): MIRANTE_AI_EVAL=1 ./scripts/eval-ai.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ "${MIRANTE_AI_EVAL:-}" != "1" ]; then
  echo "Avaliação real desabilitada: defina MIRANTE_AI_EVAL=1 para executar (fora do gate/CI)." >&2
  exit 2
fi

required=(
  APP_AI_ENABLED
  APP_AI_BASE_URL
  APP_AI_MODEL
  APP_AI_API_KEY
  APP_AI_INPUT_USD_PER_MILLION
  APP_AI_OUTPUT_USD_PER_MILLION
)
missing=0
for name in "${required[@]}"; do
  if [ -z "${!name:-}" ]; then
    echo "Variável obrigatória ausente: $name" >&2
    missing=1
  fi
done
if [ "$missing" -ne 0 ]; then
  exit 2
fi
if [ "${APP_AI_ENABLED,,}" != "true" ]; then
  echo "APP_AI_ENABLED deve ser true para a avaliação real." >&2
  exit 2
fi
for name in "${required[@]}"; do
  export "$name"
done

if [ ! -f workers/java/target/mirante-java-worker.jar ]; then
  echo "Worker Java ausente; construindo com ./scripts/check-worker-java.sh..." >&2
  ./scripts/check-worker-java.sh
fi

resolve_repo_path() {
  case "$1" in
    /*) printf '%s' "$1" ;;
    *) printf '%s/%s' "$ROOT" "$1" ;;
  esac
}

if [ -n "${MIRANTE_AI_EVAL_GOLD_SET:-}" ]; then
  MIRANTE_AI_EVAL_GOLD_SET="$(resolve_repo_path "$MIRANTE_AI_EVAL_GOLD_SET")"
  export MIRANTE_AI_EVAL_GOLD_SET
fi

if [ -n "${MIRANTE_AI_EVAL_OUTPUT:-}" ]; then
  REPORT="$(resolve_repo_path "$MIRANTE_AI_EVAL_OUTPUT")"
else
  REPORT="$ROOT/backend/target/ai-eval/report.json"
fi
export MIRANTE_AI_EVAL_OUTPUT="$REPORT"

cd backend
./mvnw -B -q -Pai-eval -Dtest=AiEvaluationHarnessTest test

echo "Relatório de avaliação: $REPORT"
