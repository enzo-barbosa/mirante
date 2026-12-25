# Mirante

[![CI](https://github.com/enzo-barbosa/mirante/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/enzo-barbosa/mirante/actions/workflows/ci.yml)
[![gitleaks](https://github.com/enzo-barbosa/mirante/actions/workflows/gitleaks.yml/badge.svg?branch=main)](https://github.com/enzo-barbosa/mirante/actions/workflows/gitleaks.yml)
[![Trivy](https://github.com/enzo-barbosa/mirante/actions/workflows/trivy.yml/badge.svg?branch=main)](https://github.com/enzo-barbosa/mirante/actions/workflows/trivy.yml)
[![CodeQL](https://github.com/enzo-barbosa/mirante/actions/workflows/codeql.yml/badge.svg?branch=main)](https://github.com/enzo-barbosa/mirante/actions/workflows/codeql.yml)

Plataforma web de inteligência arquitetural e análise estática de sistemas: envia um projeto, entende a estrutura, navega pelos fluxos de operação e revisa achados de desempenho com evidência.

> **Estado atual:** a fonte única de status de implementação é [docs/estado.md](docs/estado.md); o plano e o escopo estão em [docs/roadmap.md](docs/roadmap.md) e [docs/produto.md](docs/produto.md).

## O que o produto é

- Ingestão de repositório público do GitHub ou arquivo ZIP, com análise estática determinística de Spring Boot (Java/Maven), React (TypeScript/Vite) e migrations SQL/Flyway.
- Mapa arquitetural navegável por níveis — módulos, tipos, endpoints, tabelas e serviços externos — e fluxo de cada operação com evidência em `arquivo:linha`.
- Achados de desempenho conservadores, com premissas, confiança, receita de verificação e recomendação contextualizada.
- Camada de IA que explica e responde perguntas citando apenas evidências validadas do modelo (sem substituir o núcleo determinístico).

## Stack

Java 21 · Spring Boot 4.2 · Maven Wrapper · React 19 · Vite 6 · TypeScript 5.7 · Node 24 (worker de análise) · PostgreSQL 17 · Docker.

## Desenvolvimento local

Requisitos: Java 21, Node 24 e Docker com Compose (para o banco local).

```bash
./scripts/gate-local.sh                 # gate local: contratos, docs, workers Java/TS, backend (Testcontainers/Docker), frontend

docker compose up -d db                 # PostgreSQL 17 em localhost:5435 (necessário para rodar o backend)
docker compose --profile tools up -d pgadmin   # opcional: http://localhost:5050

(cd workers/java && ./mvnw -q -DskipTests package)  # jar do worker Java usado pela fila
(cd workers/ts && npm ci && npm run build && npm test)   # worker TS: build, testes/cobertura e fatos v0 sobre fixture
cd backend && SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run    # API em http://localhost:8080 (health em /actuator/health; storage em ./data)
cd frontend && npm install && npm run dev      # SPA em http://localhost:5174
```

O perfil `local` usa login simulado (`POST /api/auth/local-login` com `{"email","displayName"}`) e cookie de sessão sem `Secure`; `test` é equivalente nos testes. Na SPA em desenvolvimento (`npm run dev`), `/login` oferece o formulário de login local além do botão Google; no build de produção só existe o botão Google OIDC. Testes E2E (`cd frontend && npm run test:e2e`) exigem o Chromium do Playwright instalado uma vez (`npx playwright install chromium`) e rodam sobre API mockada; o spike de desempenho é `npm run test:perf`. O perfil default/produção usa somente Google OIDC e exige `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET` no ambiente (sem fallback para login simulado). A API de consulta (`/api/runs/{runId}`, `/overview`, `/module-map`, `/node?key=`, `/neighbors?key=`, `/flows`, `/flows/detail?key=`, `/search?q=`, `/evidence/{id}/snippet`, `/findings`) exige sessão e ownership; `GET /api/runs/{runId}/status` acompanha `queued/running/succeeded/failed/cancelled` com estágio/progresso/erro e `POST /api/runs/{runId}/cancel` (sessão+CSRF) cancela queued ou sinaliza running; contratos, cookies/CSRF, projetos, fila/worker/cancelamento/recuperação e erros em [docs/arquitetura/plataforma.md](docs/arquitetura/plataforma.md) e [docs/arquitetura/persistencia.md](docs/arquitetura/persistencia.md). O upload ZIP (`POST /api/projects/{projectId}/snapshots/zip`, multipart `file`) e a submissão de repositório público do GitHub (`POST /api/projects/{projectId}/snapshots/github`, JSON `{"url":"https://github.com/<owner>/<repo>[/tree/<ref>]"}`) exigem sessão/CSRF e criam snapshot `pending`/run `queued`; o worker único no backend executa a ingestão pendente, chama o worker Java em subprocesso (jar acima, ou `APP_WORKER_JAVA_JAR`) e, quando o snapshot tem workspace frontend (`frontend/` ou `tsconfig.json` na raiz), o worker TypeScript (Node 24; CLI em `workers/ts/dist/cli.js`, ou `APP_WORKER_TS_CLI`/`APP_WORKER_NODE_EXECUTABLE`), correlaciona os fatos Java+TS com vínculo `http_calls`/fluxos `e2e` e publica o modelo; contratos, limites, SSRF e erros em [docs/arquitetura/ingestao.md](docs/arquitetura/ingestao.md), [docs/arquitetura/analisadores.md](docs/arquitetura/analisadores.md) e [docs/arquitetura/correlacao.md](docs/arquitetura/correlacao.md).

Copie `.env.example` para `.env` apenas se precisar mudar portas ou credenciais locais; `.env` não é versionado. Se mudar as credenciais do Compose, exporte também `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` para o backend; `APP_STORAGE_ROOT` muda o volume local (default `./data`) e `APP_WORKER_JAVA_JAR` aponta para o fat jar do worker. Limites ativos por padrão: 1 análise ativa por usuário, fila global de 10, ~250 MiB/usuário e retenção de 24 h (`app.limits`/`app.cleanup`); `APP_INGESTION_ENABLED=false` é o kill switch de submissões. Os testes de integração do backend usam Testcontainers `postgres:17-alpine`, exigem Docker daemon e os workers já construídos (jar Java e CLI TS; rode `./scripts/check-worker-java.sh` e `./scripts/check-worker-ts.sh` ou os comandos acima antes de `./mvnw verify` direto no backend).

## Demo local

Com o PostgreSQL, o backend no perfil `local`, os workers construídos e a SPA em execução (comandos acima), a demo oficial reproduzível usa o próprio Mirante como snapshot source-only:

```bash
./scripts/demo-local.sh
```

O script autentica via login local de desenvolvimento, cria um projeto chamado `Mirante`, envia um ZIP gerado com `git archive HEAD` (sem `node_modules`, `target` nem `.git`), acompanha o run até concluir e imprime as URLs de arquitetura, fluxos, achados e IA. Para analisar um repositório público — a Editalux, quando disponível — use `./scripts/demo-local.sh --github https://github.com/<owner>/<repo>`; `--help` lista as opções e variáveis (`MIRANTE_API_URL`, `MIRANTE_FRONTEND_URL`, `MIRANTE_DEMO_TIMEOUT`, etc.). A demo não altera o backend nem versiona dados; o seed de produção fica para F9.

## Documentação

- [docs/README.md](docs/README.md) — mapa técnico e matriz de autoridade (quem é dono de cada fato).
- [AGENTS.md](AGENTS.md) — regras e mapa de leitura para assistentes de IA.
- [docs/processo.md](docs/processo.md) — git, PRs, WIP=1, Issues, DoD e ADRs.
- [docs/arquitetura/visao-geral.md](docs/arquitetura/visao-geral.md) — componentes, fronteiras e invariantes.

Licença: [MIT](LICENSE).
