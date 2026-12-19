#!/usr/bin/env bash
# Backend: build + testes via Maven Wrapper (Java 21). Usado pelo gate local e pelo job `backend`.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/backend"

./mvnw -B -q verify
