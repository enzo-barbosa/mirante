#!/usr/bin/env bash
# Demo local reproduzível do Mirante: autentica no perfil local, cria um projeto
# e envia o próprio repositório (ou um GitHub público) para análise source-only.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
API_URL="${MIRANTE_API_URL:-http://localhost:8080}"
FRONTEND_URL="${MIRANTE_FRONTEND_URL:-http://localhost:5174}"
DEMO_EMAIL="${MIRANTE_DEMO_EMAIL:-demo@mirante.local}"
DEMO_NAME="${MIRANTE_DEMO_NAME:-Demo Mirante}"
PROJECT_NAME="${MIRANTE_DEMO_PROJECT:-Mirante}"
TIMEOUT_SECONDS="${MIRANTE_DEMO_TIMEOUT:-180}"
POLL_SECONDS="${MIRANTE_DEMO_POLL:-3}"
GITHUB_URL=""

usage() {
  cat <<'EOF'
Uso: ./scripts/demo-local.sh [opções]

Executa a demo oficial contra um backend local com o perfil `local`:
autentica via login simulado, cria um projeto, envia um snapshot source-only,
aguarda a análise concluir e imprime a URL da análise na SPA.

Sem opções, envia o snapshot do commit atual do próprio Mirante (git archive HEAD).

Opções:
  --github URL     Envia um repositório público do GitHub em vez do ZIP local.
                   Ex.: --github https://github.com/dono/editalux
  --api URL        Sobrescreve a URL da API (default: http://localhost:8080).
  --frontend URL   Sobrescreve a URL da SPA (default: http://localhost:5174).
  --project NAME   Nome do projeto criado (default: Mirante).
  -h, --help       Mostra esta ajuda.

Variáveis de ambiente aceitas: MIRANTE_API_URL, MIRANTE_FRONTEND_URL,
MIRANTE_DEMO_EMAIL, MIRANTE_DEMO_NAME, MIRANTE_DEMO_PROJECT,
MIRANTE_DEMO_TIMEOUT (segundos), MIRANTE_DEMO_POLL (segundos).

Pré-requisitos:
  - curl, git e node disponíveis;
  - PostgreSQL local (`docker compose up -d db`);
  - backend em execução com `SPRING_PROFILES_ACTIVE=local` (porta 8080);
  - workers construídos (`workers/java/target/mirante-java-worker.jar` e
    `workers/ts/dist/cli.js`), conforme o README;
  - SPA em execução (`cd frontend && npm run dev`) para abrir a URL impressa.
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --github)
      [ "$#" -ge 2 ] || { echo "Erro: --github exige uma URL." >&2; exit 2; }
      GITHUB_URL="$2"
      shift 2
      ;;
    --api)
      [ "$#" -ge 2 ] || { echo "Erro: --api exige uma URL." >&2; exit 2; }
      API_URL="$2"
      shift 2
      ;;
    --frontend)
      [ "$#" -ge 2 ] || { echo "Erro: --frontend exige uma URL." >&2; exit 2; }
      FRONTEND_URL="$2"
      shift 2
      ;;
    --project)
      [ "$#" -ge 2 ] || { echo "Erro: --project exige um nome." >&2; exit 2; }
      PROJECT_NAME="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Erro: opção desconhecida: $1 (use --help)." >&2
      exit 2
      ;;
  esac
done

API_URL="${API_URL%/}"
FRONTEND_URL="${FRONTEND_URL%/}"

for command_name in curl git node; do
  if ! command -v "$command_name" >/dev/null 2>&1; then
    echo "Erro: comando obrigatório não encontrado: $command_name" >&2
    exit 1
  fi
done

if ! [[ "$TIMEOUT_SECONDS" =~ ^[0-9]+$ ]] || [ "$TIMEOUT_SECONDS" -le 0 ]; then
  echo "Erro: MIRANTE_DEMO_TIMEOUT deve ser um inteiro positivo de segundos." >&2
  exit 2
fi
if ! [[ "$POLL_SECONDS" =~ ^[0-9]+$ ]] || [ "$POLL_SECONDS" -le 0 ]; then
  echo "Erro: MIRANTE_DEMO_POLL deve ser um inteiro positivo de segundos." >&2
  exit 2
fi

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/mirante-demo.XXXXXX")"
cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

COOKIE_JAR="$TMP_DIR/cookies.txt"
RESPONSE_FILE="$TMP_DIR/response.json"

json_get() {
  local file="$1" path="$2"
  node -e '
    const fs = require("node:fs");
    const data = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
    let value = data;
    for (const part of process.argv[2].split(".")) {
      if (value === null || value === undefined) process.exit(1);
      value = value[part];
    }
    if (value === null || value === undefined || typeof value === "object") process.exit(1);
    process.stdout.write(String(value));
  ' "$file" "$path"
}

print_response_error() {
  echo "Resposta da API:" >&2
  if [ -s "$RESPONSE_FILE" ]; then
    cat "$RESPONSE_FILE" >&2
    echo >&2
  else
    echo "(vazia)" >&2
  fi
}

if ! curl -fsS "$API_URL/actuator/health" >/dev/null 2>&1; then
  cat >&2 <<EOF
Erro: backend não respondeu em $API_URL/actuator/health.

Para rodar a demo local:
  1. docker compose up -d db
  2. (cd workers/java && ./mvnw -q -DskipTests package)
  3. (cd workers/ts && npm ci && npm run build)
  4. (cd backend && SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run)
  5. ./scripts/demo-local.sh

Consulte o README.md para detalhes de armazenamento e variáveis de ambiente.
EOF
  exit 1
fi

echo "==> Autenticando em $API_URL (perfil local)"
LOGIN_STATUS="$(
  curl -sS -o "$RESPONSE_FILE" -w '%{http_code}' \
    -c "$COOKIE_JAR" \
    -H 'Content-Type: application/json' \
    --data "$(DEMO_EMAIL="$DEMO_EMAIL" DEMO_NAME="$DEMO_NAME" node -e 'process.stdout.write(JSON.stringify({ email: process.env.DEMO_EMAIL, displayName: process.env.DEMO_NAME }))')" \
    "$API_URL/api/auth/local-login"
)"
if [ "$LOGIN_STATUS" != "200" ]; then
  echo "Erro: login local falhou (HTTP $LOGIN_STATUS). Verifique se o backend está no perfil local." >&2
  print_response_error
  exit 1
fi

ME_STATUS="$(
  curl -sS -o "$RESPONSE_FILE" -w '%{http_code}' \
    -b "$COOKIE_JAR" -c "$COOKIE_JAR" "$API_URL/api/auth/me"
)"
if [ "$ME_STATUS" != "200" ]; then
  echo "Erro: não foi possível obter a sessão em /api/auth/me (HTTP $ME_STATUS)." >&2
  print_response_error
  exit 1
fi

CSRF_TOKEN="$(awk '$6 == "XSRF-TOKEN" { value = $7 } END { print value }' "$COOKIE_JAR")"
if [ -z "$CSRF_TOKEN" ]; then
  echo "Erro: cookie XSRF-TOKEN não foi emitido pelo backend." >&2
  exit 1
fi

api_post_json() {
  local url="$1" payload="$2"
  curl -sS -o "$RESPONSE_FILE" -w '%{http_code}' \
    -b "$COOKIE_JAR" -c "$COOKIE_JAR" \
    -H "X-XSRF-TOKEN: $CSRF_TOKEN" \
    -H 'Content-Type: application/json' \
    --data "$payload" \
    "$url"
}

echo "==> Criando projeto \"$PROJECT_NAME\""
CREATE_STATUS="$(
  api_post_json "$API_URL/api/projects" "$(
    PROJECT_NAME="$PROJECT_NAME" node -e 'process.stdout.write(JSON.stringify({ name: process.env.PROJECT_NAME }))'
  )"
)"
if [ "$CREATE_STATUS" != "201" ]; then
  echo "Erro: criação do projeto falhou (HTTP $CREATE_STATUS)." >&2
  print_response_error
  exit 1
fi
PROJECT_ID="$(json_get "$RESPONSE_FILE" id)"

if [ -n "$GITHUB_URL" ]; then
  echo "==> Enviando repositório público do GitHub: $GITHUB_URL"
  SUBMIT_STATUS="$(
    api_post_json "$API_URL/api/projects/$PROJECT_ID/snapshots/github" "$(
      GITHUB_URL="$GITHUB_URL" node -e 'process.stdout.write(JSON.stringify({ url: process.env.GITHUB_URL }))'
    )"
  )"
  if [ "$SUBMIT_STATUS" != "202" ]; then
    echo "Erro: submissão GitHub falhou (HTTP $SUBMIT_STATUS)." >&2
    print_response_error
    exit 1
  fi
else
  echo "==> Gerando ZIP source-only do commit atual do Mirante (git archive HEAD)"
  ZIP_PATH="$TMP_DIR/mirante.zip"
  git -C "$ROOT" archive --format=zip HEAD >"$ZIP_PATH"
  if [ ! -s "$ZIP_PATH" ]; then
    echo "Erro: não foi possível gerar o ZIP do repositório atual." >&2
    exit 1
  fi
  echo "==> Enviando snapshot ZIP ($(wc -c <"$ZIP_PATH" | tr -d ' ') bytes)"
  SUBMIT_STATUS="$(
    curl -sS -o "$RESPONSE_FILE" -w '%{http_code}' \
      -b "$COOKIE_JAR" -c "$COOKIE_JAR" \
      -H "X-XSRF-TOKEN: $CSRF_TOKEN" \
      -F "file=@$ZIP_PATH;type=application/zip" \
      "$API_URL/api/projects/$PROJECT_ID/snapshots/zip"
  )"
  if [ "$SUBMIT_STATUS" != "202" ]; then
    echo "Erro: submissão ZIP falhou (HTTP $SUBMIT_STATUS)." >&2
    print_response_error
    exit 1
  fi
fi

RUN_ID="$(json_get "$RESPONSE_FILE" runId)"
echo "==> Análise enfileirada: run $RUN_ID"

DEADLINE=$(( $(date +%s) + TIMEOUT_SECONDS ))
LAST_PROGRESS=""
while [ "$(date +%s)" -le "$DEADLINE" ]; do
  STATUS_CODE="$(
    curl -sS -o "$RESPONSE_FILE" -w '%{http_code}' \
      -b "$COOKIE_JAR" -c "$COOKIE_JAR" \
      "$API_URL/api/runs/$RUN_ID/status"
  )"
  if [ "$STATUS_CODE" != "200" ]; then
    echo "Erro: falha ao consultar status do run (HTTP $STATUS_CODE)." >&2
    print_response_error
    exit 1
  fi
  RUN_STATUS="$(json_get "$RESPONSE_FILE" status || true)"
  RUN_STAGE="$(json_get "$RESPONSE_FILE" stage || true)"
  RUN_PROGRESS="$(json_get "$RESPONSE_FILE" progress || true)"
  PROGRESS_LINE="$RUN_STATUS · ${RUN_STAGE:-—} · ${RUN_PROGRESS:-?}%"
  if [ "$PROGRESS_LINE" != "$LAST_PROGRESS" ]; then
    echo "    $PROGRESS_LINE"
    LAST_PROGRESS="$PROGRESS_LINE"
  fi
  case "$RUN_STATUS" in
    succeeded)
      cat <<EOF

Demo concluída com sucesso.
  Projeto: $PROJECT_ID
  Análise: $RUN_ID
  Arquitetura: $FRONTEND_URL/runs/$RUN_ID/architecture
  Fluxos:      $FRONTEND_URL/runs/$RUN_ID/flows
  Achados:     $FRONTEND_URL/runs/$RUN_ID/findings
  IA:          $FRONTEND_URL/runs/$RUN_ID/ai
EOF
      exit 0
      ;;
    failed|cancelled)
      echo "Erro: análise terminou com status $RUN_STATUS." >&2
      ERROR_CODE="$(json_get "$RESPONSE_FILE" error.code 2>/dev/null || true)"
      ERROR_MESSAGE="$(json_get "$RESPONSE_FILE" error.message 2>/dev/null || true)"
      echo "  ${ERROR_MESSAGE:-sem mensagem} (${ERROR_CODE:-sem código})" >&2
      exit 1
      ;;
  esac
  sleep "$POLL_SECONDS"
done

echo "Erro: timeout de ${TIMEOUT_SECONDS}s aguardando a análise $RUN_ID concluir." >&2
echo "Último status: ${LAST_PROGRESS:-desconhecido}" >&2
exit 1
