---
status: ativo
dono: arquitetura
atualizado: 2026-12-23
revisar_quando: mudar autenticação, sessão, CSRF, perfis de login, ownership, API de projetos, fila/worker/estágios/progresso, cancelamento/heartbeat/recuperação, limites/quotas/kill switch/retenção, detecção de workspaces frontend, API de status ou catálogo de erros de plataforma
---

# Arquitetura — Plataforma: contas, sessão, CSRF, projetos, fila e worker

Dono do contrato de **contas Google, sessão no servidor, CSRF, perfis de login, ownership, API de projetos (F3a), fila/worker/estágios/progresso/status/cancelamento/heartbeat/recuperação da análise (F3d/F3e-1) e limites/quotas/kill switch/retenção (F3e-2)**. A decisão está no [ADR-0008](../adr/0008-contas-fila-e-limites.md); a nomenclatura dos códigos de erro, no [ADR-0013](../adr/0013-codigos-de-erro-da-api-em-ingles.md); schema/persistência em [persistencia.md](persistencia.md); ingestão em [ingestao.md](ingestao.md). Status em [estado.md](../estado.md).

## 1. Fronteira

- **Contrato F3a:** login Google OIDC em produção/default; login simulado restrito a `local`/`test`; sessão no PostgreSQL via Spring Session JDBC; cookie `HttpOnly`/`SameSite=Lax`/`Secure` (fora de `local`/`test`); CSRF em cookie + header; `GET /api/auth/me`, `POST /api/auth/logout`; CRUD de projetos (limite 5/usuário); ownership em todos os endpoints `/api/runs/{runId}/**`.
- **Contrato F3d:** fila no banco (`analysis_run`), worker único, estágios/progresso, execução de ingestão pendente, worker Java em subprocesso isolado e publicação atômica até `succeeded`/`failed`; `GET /api/runs/{runId}/status` permite ao dono acompanhar qualquer status.
- **Contrato F3e-1:** `POST /api/runs/{runId}/cancel` (queued/running), heartbeat do worker, sinal de cancelamento e recuperação no startup de runs presos em `running` (`ANALYSIS_INTERRUPTED`/`cancelled`), com `V4` (`heartbeat_at`/`cancel_requested_at`/status `cancelled`).
- **Contrato F3e-2:** quotas de run ativo/fila/armazenamento nas submissões, kill switch `app.ingestion.enabled`, retenção/limpeza de 24 h e órfãos, eventos de ciclo de vida/limpeza e fechamento da F3; sem migração/ADR novo.
- **Explicitamente fora da F3 (próximas fases):** UI (F4), worker TS/React (F5), motor de regras/achados (F6b; o estágio `applying_rules` executa o `RuleEngine`), IA (F7) e deploy/operação (F8).
- **Sem RLS, papéis administrativos ou times:** o dono do projeto é o usuário da sessão; autorização acontece no serviço.

## 2. Perfis, OAuth e configuração

- **Produção/default:** `spring.profiles.default=prod` em `application.yml`; o perfil `prod`/default usa somente Google OIDC (`application-prod.yml`). Exige `GOOGLE_CLIENT_ID` e `GOOGLE_CLIENT_SECRET` via ambiente (sem defaults, sem segredo versionado; placeholders em `.env.example`). Sem fallback para login simulado: o endpoint e o controller local não são registrados fora de `local`/`test`.
- **Local/teste:** `SPRING_PROFILES_ACTIVE=local` (ou `test` nos testes) habilita `POST /api/auth/local-login` por `@Profile({"local","test"})`; não há chamada de rede ao Google. Cookie de sessão usa `Secure=false` apenas nesses perfis, para HTTP local.
- **Google OIDC:** escopos `openid email profile`; endpoints explícitos de autorização, token, userinfo e JWK do Google em `application-prod.yml` (sem discovery de rede no boot). Login bem-sucedido redireciona para `app.auth.success-redirect-url` (default `/api/auth/me`). Falha de autenticação → 401 no envelope de erro.
- **Mapeamento de conta:** o atributo `sub` do Google é a identidade (`app_user.google_sub`, único). `email` é normalizado (trim/minúsculas) e `display_name` é opcional; login por `sub` existente atualiza email e, se enviado, nome; ausente cria `AppUser` com UUID. `google_sub` é nullable apenas para linhas legadas/testes diretos; todo login Google/local grava um `sub` (`local:<email>` no login simulado).
- **Worker:** `app.worker.*` (defaults e validação na §6.2); o jar do worker Java é `workers/java/target/mirante-java-worker.jar` e o CLI do worker TS é `workers/ts/dist/cli.js` (builds em `workers/java/` e `workers/ts/`).

## 3. Sessão, cookie e CSRF

- **Sessão:** Spring Session JDBC; tabelas `spring_session`/`spring_session_attributes` na migração `V2__accounts_sessions.sql`, com `spring.session.jdbc.initialize-schema=never` (Flyway é o dono do schema). A sessão sobrevive a restart do backend; logout invalida a sessão e o cookie.
- **Cookie de sessão:** `SESSION`, `HttpOnly`, `SameSite=Lax`, `Path=/`, `Secure=true` fora de `local`/`test` (false apenas em `application-local.yml`/`application-test.yml`).
- **CSRF:** `CookieCsrfTokenRepository` emite cookie legível por JS `XSRF-TOKEN` (`SameSite=Lax`, `Path=/`, sem `HttpOnly`) e exige header `X-XSRF-TOKEN` em métodos mutantes de `/api/**`; `GET /api/auth/me` força a emissão/atualização do cookie. O único `POST` isento é `POST /api/auth/local-login`, registrado apenas em `local`/`test`. `POST /api/auth/logout` exige CSRF.
- **Logout:** somente `POST /api/auth/logout`; com CSRF válido → 204, sessão removida e cookie limpo. Sem CSRF → 403 `CSRF_INVALID`.
- **Principal:** `MiranteUserPrincipal` implementa `OAuth2User` e `Serializable` (id interno, `google_sub`, email, `display_name`), com autoridade `ROLE_USER`; é serializado na sessão JDBC.

## 4. Rotas de autenticação e usuário

| Rota | Contrato |
|---|---|
| `GET /oauth2/authorization/google` e callback `/login/oauth2/code/google` | Fluxo OAuth2/OIDC padrão do Spring Security (produção/default). |
| `GET /api/auth/me` | Autenticado → 200 `{"id","email","displayName"}` e emite/atualiza `XSRF-TOKEN`; anônimo → 401 `UNAUTHENTICATED`. |
| `POST /api/auth/logout` | Autenticado + CSRF → 204 sem corpo; sem CSRF → 403 `CSRF_INVALID`; anônimo/sem sessão em rota protegida → 401 `UNAUTHENTICATED` conforme a cadeia. |
| `POST /api/auth/local-login` | **Somente `local`/`test`.** Body `{"email","displayName"?}`; email válido é normalizado, `displayName` opcional (≤200). Retorna 200 `UserView`, cria/atualiza `app_user` por `local:<email>` e cria nova sessão (invalida sessão anterior). Ausente em produção/default. |

## 5. Projetos

| Rota | Contrato |
|---|---|
| `GET /api/projects` | Autenticado; 200 `{"items":[{"id","name","createdAt"}]}` somente do dono, em ordem estável de criação/`id`. |
| `GET /api/projects` | Autenticado; 200 `{"items":[{"id","name","createdAt"}]}` somente do dono, em ordem estável de criação/`id`. |
| `GET /api/projects/{projectId}` | Dono → 200 `{"id","name","createdAt","runs":[{"runId","snapshotId","sourceType","sourceRef","snapshotStatus","status","stage","progress","error":{"code","message"}\|null,"createdAt","startedAt","finishedAt","updatedAt"}]}`; runs em ordem `created_at DESC, id DESC`; projeto ausente/de terceiro → 404 `PROJECT_NOT_FOUND`; anônimo 401. |
| `POST /api/projects` | Body `{"name"}`; `name` sofre trim, exige 1..80 caracteres sem controle; 201 `ProjectView`. Limite de **5 projetos por usuário** (com lock da linha do usuário na criação) → 409 `PROJECT_LIMIT_REACHED`. |
| `DELETE /api/projects/{projectId}` | Dono → 204; projeto ausente ou de terceiro → 404 `PROJECT_NOT_FOUND`. A exclusão apaga em cascata no banco (snapshots/runs/modelo/artefatos/cobertura) e remove `snapshots/<snapshotId>`, `runs/<runId>` e `tmp/worker/<runId>` do volume após o commit; falha de volume é registrada sem detalhes e o órfão entra na limpeza da F3e. |

`createdAt` é serializado em ISO-8601 UTC. UUID inválido/JSON malformado/nome inválido → 400 `INVALID_PARAMETER`.

### 5.1 Limites/uso do dashboard (F4a)

`GET /api/account/limits` (autenticado; somente o próprio uso) → 200:

```json
{
  "projects": 1,
  "maxProjects": 5,
  "activeRuns": 0,
  "maxActiveRunsPerUser": 1,
  "queuedRuns": 0,
  "maxQueueSize": 10,
  "storageUsedBytes": 0,
  "maxStorageBytesPerUser": 262144000
}
```

`activeRuns` conta runs `queued`/`running` do dono; `queuedRuns` é a fila global `queued`; `storageUsedBytes` usa o cálculo real da §6.7; os limites vêm de `app.limits`/`ProjectService.MAX_PROJECTS_PER_USER`. Anônimo → 401 `UNAUTHENTICATED`.

## 6. Fila, worker e execução (F3d)

### 6.1 Fila e estágios

A fila é a própria tabela `analysis_run`; não há broker, Redis ou fila em memória.

| Situação | `status` | `stage` | `progress` | Contrato |
|---|---|---|---:|---|
| Submissão | `queued` | `queued` | 0 | `POST /snapshots/zip`/`github` cria snapshot `pending` + run; nada executa até o claim. |
| Claim | `running` | `ingesting` | 10 | Transação curta escolhe o próximo `queued` em ordem `(created_at, id)` com `FOR UPDATE SKIP LOCKED`, marca `running`, grava `started_at` (`COALESCE`) e `heartbeat_at`, limpa `error_*`/`finished_at`/`cancel_requested_at` e confirma antes do trabalho externo. |
| Ingestão | `running` | `ingesting` | 10 | Snapshot `pending`: chama `SnapshotIngestionService` (ZIP) ou `GitHubIngestionService` (GitHub) pelo `source_type`; snapshot `ready` é aceito sem reingestão; ausência/status inválido/fonte desconhecida → `INGESTION_FAILED`. |
| Fatos | `running` | `parsing` | 30 | Executa o worker Java em subprocesso sobre o snapshot e, quando há workspace frontend detectável, o worker TypeScript em subprocesso Node isolado; cada saída fica em `tmp/worker/<runId>/facts.json` durante sua execução e o diretório é limpo ao final. |
| Correlação | `running` | `correlating` | 55 | `AnalysisPipelineService.prepare` valida fatos, correlaciona, gera fluxos e grava o artefato de fatos. |
| Regras | `running` | `applying_rules` | 75 | `AnalysisPipelineService.applyRules` executa o `RuleEngine` determinístico sobre o modelo + `ruleFacts` (F6b): gera `findings`, diagnósticos `RULE_ERROR`/`RULE_LOW_CONFIDENCE`, cobertura `rules.*` e `rulesetVersion`; erro de regra não derruba o run; `low` não vira achado. |
| Publicação | `running` | `publishing` | 90 | Publicação atômica do modelo/fluxos/cobertura/artefato e atualização do run. |
| Sucesso | `succeeded` | `published` | 100 | `versions`/`summary` preenchidos, `error_*` nulos, `finished_at`; consultas F2 liberadas. |
| Falha | `failed` | `failed` | mantido | `error_code`/`error_message` sanitizada, `finished_at`; sem modelo parcial; artefato recém-gravado é removido. |
| Cancelada | `cancelled` | `cancelled` | mantido | `cancel_requested_at`/`finished_at`; `error_*` nulos; sem modelo; `progress` do estágio em que parou. |

- **Worker único:** `RunQueueWorker.processNext()` é `synchronized`, reivindica e executa no máximo um run por chamada e retorna `true` se havia run; o scheduler `@Scheduled(fixedDelayString="${app.worker.poll-interval-ms:1000}")` chama `processNext()` somente depois de `RunRecoveryService` pronto. `FOR UPDATE SKIP LOCKED` também impede dois processos/instâncias de reivindicarem o mesmo run.
- **Atualização de estágio:** `RunStateService.updateStage` só altera linhas com `status='running'` e também atualiza `heartbeat_at`; run já finalizado ignora atualizações tardias. O claim é confirmado antes da ingestão/worker; não há transação aberta durante subprocesso ou rede.
- **Testes:** com `app.worker.enabled=false` o scheduler não é registrado; os testes chamam `processNext()` manualmente para execução determinística.

### 6.2 Configuração `app.worker`

| Propriedade | Default | Contrato |
|---|---|---|
| `enabled` | `true` (`false` em `application-test.yml`) | Liga/desliga o scheduler; `processNext()` continua disponível para chamada manual/testes. |
| `java-jar` | `../workers/java/target/mirante-java-worker.jar` | Caminho do fat jar do worker Java; resolvido relativo ao diretório de execução do backend. Pode ser sobrescrito por `APP_WORKER_JAVA_JAR` (ambiente) ou propriedade Spring. |
| `ts-cli` | `../workers/ts/dist/cli.js` | Caminho do CLI compilado do worker TypeScript; resolvido relativo ao diretório de execução do backend. Pode ser sobrescrito por `APP_WORKER_TS_CLI` (ambiente) ou propriedade Spring. |
| `node-executable` | `node` | Executável Node usado pelo runner TS; nome simples é resolvido pelo `PATH` do processo backend antes de limpar o ambiente do filho; aceita caminho absoluto/relativo. Pode ser sobrescrito por `APP_WORKER_NODE_EXECUTABLE`. |
| `ts-max-old-space-size` | `768` | Valor passado em `--max-old-space-size=<N>` ao Node (MiB); inteiro positivo (inválido falha na criação do bean). |
| `timeout` | `5m` | Tempo máximo de cada subprocesso (Java e TS); deve ser positivo (inválido falha na criação do bean). |
| `max-heap` | `768m` | Valor passado em `-Xmx` ao worker Java; formato `^[1-9][0-9]{0,4}[mMgG]$` (inválido falha na criação do bean). |
| `poll-interval-ms` | `1000` | Intervalo do scheduler entre chamadas a `processNext()`. |
| `heartbeat-interval-ms` | `5000` | Intervalo máximo entre heartbeats (`heartbeat_at`) durante o subprocesso; deve ser positivo (inválido falha na criação do bean). |

### 6.3 Subprocesso do worker Java e falhas

- **Comando fixo, sem shell:** `<java do JVM atual> -Xmx<max-heap> -jar <java-jar> --root <app.storage.root>/snapshots/<snapshotId> --output <app.storage.root>/tmp/worker/<runId>/facts.json`.
- **Ambiente e streams:** diretório de trabalho `tmp/worker/<runId>`; `ProcessBuilder.environment()` é limpo e recebe apenas `LANG=C.UTF-8` e `LC_ALL=C.UTF-8` (sem banco, OAuth, GitHub, LLM ou qualquer segredo); `stdin` é fechado; `stdout`/`stderr` são descartados (`DISCARD`), sem log de conteúdo/fonte.
- **Limites e cleanup:** timeout expirado chama `destroyForcibly` e gera `WORKER_TIMEOUT`; a espera é em fatias de ~250 ms com `heartbeat` periódico e checagem de cancelamento (`RunMonitor`); cancelamento também chama `destroyForcibly`, lança `RunCancelledException` (não vira `error_code`) e remove `tmp/worker/<runId>`; saída deve ser arquivo regular (sem seguir symlink), com conteúdo UTF-8 ≤ 64 MiB (`ARTIFACT_TOO_LARGE` acima; ausência/erro/tipo inválido → `WORKER_FAILED`); jar/snapshot ausente, exit ≠ 0 ou falha de execução/leitura → `WORKER_FAILED`; `tmp/worker/<runId>` é removido em sucesso, falha e cancelamento.
- **Worker TypeScript (F5b/F8a):** o `TsWorkerProcessRunner` executa o CLI Node em subprocesso isolado quando o snapshot tem workspace frontend detectável: `frontend/` como diretório real (sem seguir symlink) ou qualquer `tsconfig.json` em profundidade até 12 (ignorando `node_modules`/`.git`/build/test/fixtures/e2e etc.), mantendo o comportamento de `frontend/` sem `tsconfig.json` (o CLI roda e registra `TSCONFIG_NOT_FOUND` sem falhar o run). Snapshot Java-only não executa o worker TS e permanece com um único artefato/adapter; snapshots com múltiplos workspaces continuam gerando um único `facts.json` TS agregado.
  - **Comando fixo, sem shell:** `<node> --max-old-space-size=<ts-max-old-space-size> <ts-cli> --root <app.storage.root>/snapshots/<snapshotId> --output <app.storage.root>/tmp/worker/<runId>/facts.json`.
  - **Isolamento e limites:** mesmo diretório de trabalho `tmp/worker/<runId>`, ambiente filho limpo apenas com `LANG=C.UTF-8`/`LC_ALL=C.UTF-8`, `stdin` fechado, `stdout`/`stderr` descartados, espera em fatias de ~250 ms com heartbeat periódico e checagem de cancelamento (`RunMonitor`), `destroyForcibly` em timeout/cancelamento (`WORKER_TIMEOUT`/`RunCancelledException`), saída regular sem symlink ≤64 MiB em UTF-8 (`ARTIFACT_TOO_LARGE` acima; ausência/erro/tipo inválido/CLI ausente/Node ausente/exit ≠ 0 → `WORKER_FAILED`) e remoção de `tmp/worker/<runId>` em sucesso, falha ou cancelamento. O worker TS não recebe segredos nem argumentos derivados do código analisado.
- **Pipeline reutilizado:** `AnalysisPipelineService.prepare` aceita um fato (Java-only) ou dois fatos (Java+TS), valida cada artefato por linguagem, correlaciona, gera fluxos, grava os artefatos e retorna `PreparedRun` com a lista de artefatos; `publishPrepared` chama `ModelPublicationService.publish` e remove todos os artefatos se a publicação falhar; `AnalysisPipelineService.run` permanece compatível com o fluxo F2 e ganha overload Java+TS. Em erro de publicação o `ModelPublicationService` marca o run `failed` com `PUBLICATION_FAILED` sem duplicar marcação; exceções inesperadas removem os artefatos preparados e gravam `PIPELINE_FAILED`. O gate local e o CI constroem o worker TS antes do backend; `./mvnw verify` direto no backend exige o CLI TS compilado (`workers/ts/dist/cli.js`) além do jar Java.
- **Códigos de falha do run:** catálogo em [persistencia.md §6](persistencia.md#6-publicação-atômica-rollback-e-versões) (inclui `WORKER_FAILED`, `WORKER_TIMEOUT`, `ARTIFACT_TOO_LARGE`, `FACTS_INVALID`, `CORRELATION_INVALID_REFERENCE`, `ARTIFACT_*`, `PUBLICATION_FAILED`, `PIPELINE_FAILED`, `INGESTION_FAILED`, `ANALYSIS_INTERRUPTED`); falhas específicas de ZIP/GitHub preservam o código estável de [ingestao.md §5](ingestao.md#5-catálogo-de-erros-de-ingestão-adr-0013). `error_message` é sanitizada (≤300 caracteres, sem controles) e nunca contém stacktrace, SQL, fonte, caminho absoluto ou segredo.

### 6.4 Cancelamento (F3e-1)

`POST /api/runs/{runId}/cancel` exige sessão, CSRF (`X-XSRF-TOKEN`, como todo método mutante) e ownership (`runId` ausente/de terceiro → 404 `RUN_NOT_FOUND` antes do status; UUID inválido → 400 `INVALID_PARAMETER`; anônimo → 401 `UNAUTHENTICATED`; sem CSRF → 403 `CSRF_INVALID`).

| Estado inicial | Resposta | Efeito |
|---|---|---|
| `queued` | **200** `RunStatusView` | Grava `status=cancelled`, `stage=cancelled`, `cancel_requested_at`/`finished_at`, `progress=0`, `error_*` nulos; o claim FIFO não pega mais o run. |
| `running` | **202** `RunStatusView` | Grava `cancel_requested_at`; o worker checa o sinal antes/depois da ingestão, durante o subprocesso, antes da correlação/publicação e na transação de publicação (lock da linha); o subprocesso é morto, artefatos preparados são descartados e o run termina `cancelled/cancelled` mantendo o `progress`, `error_*` nulos e `finished_at`. |
| `cancelled` | **200** `RunStatusView` | Idempotente. |
| `succeeded`/`failed` | **409** `RUN_NOT_CANCELLABLE` | Estado terminal não é alterado. |

O DTO de `GET /api/runs/{runId}/status` permanece o mesmo (`runId,status,stage,progress,error,createdAt,startedAt,finishedAt,updatedAt`); o status `cancelled` é adicionado aos valores possíveis e as rotas F2 continuam retornando 409 `RUN_NOT_SUCCEEDED` para cancelados. O cancelamento não apaga snapshot/arquivos na hora: runs `failed`/`cancelled` e seus snapshots/volume são removidos pela retenção de 24 h da F3e-2 ([§6.8](#68-retenção-limpeza-e-órfãos-f3e-2)).

### 6.5 Heartbeat e recuperação após crash (F3e-1)

- **Heartbeat:** `analysis_run.heartbeat_at` é gravado no claim, em cada `updateStage` e periodicamente pelo worker durante o subprocesso (`heartbeat-interval-ms`); é interno (não aparece no DTO de status) e serve de evidência de atividade.
- **Sinal de parada:** `RunStateService.shouldStop` é verdadeiro se `cancel_requested_at` está preenchido, se o status deixou de ser `running` ou se o run não existe mais; o `RunExecutionService` verifica o sinal entre estágios e o `WorkerProcessRunner` a cada fatia de espera.
- **Recuperação no startup:** `RunRecoveryService` (`ApplicationRunner`, antes de o scheduler processar a fila) trava e resolve todo run ainda em `running`: sem pedido de cancelamento → `status=failed`, `stage=failed`, `error_code=ANALYSIS_INTERRUPTED`, mensagem sanitizada e `finished_at`; com `cancel_requested_at` → `cancelled/cancelled`, `error_*` nulos. Remove `runs/<runId>` e `tmp/worker/<runId>` parciais; se o snapshot ainda estava `pending`, marca `snapshot.status=failed` e remove staging/extração/snapshot parcial. Snapshot `ready` é preservado até a retenção da F3e-2 (§6.8); runs `succeeded`/`failed`/`cancelled` não são alterados.
- **Publicação × cancelamento:** `ModelPublicationService.publish` adquire lock da linha (`FOR UPDATE`); se houver `cancel_requested_at`, a transação de publicação faz rollback, marca o run `cancelled` em transação separada e retorna `RUN_CANCELLED` (o artefato recém-gravado é removido por `publishPrepared`). `markFailed`/`markRunning` não sobrescrevem runs terminais (`succeeded`/`cancelled`).

### 6.6 Status da análise

`GET /api/runs/{runId}/status` expõe ao **dono** o status de execução em qualquer estado (`queued`, `running`, `succeeded`, `failed`, `cancelled`), com estágio, progresso, erro estruturado e timestamps; o contrato de rota, DTO e precedência de erros está em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d). As demais rotas `/api/runs/{runId}/**` continuam exigindo `succeeded` (`409 RUN_NOT_SUCCEEDED` para o dono de run não publicado).

### 6.7 Quotas, armazenamento e kill switch (F3e-2)

Aplicadas nas submissões ZIP e GitHub (após ownership e kill switch) dentro da transação de criação do snapshot/run, serializadas por `pg_advisory_xact_lock`; a ordem das recusas é run ativo do dono → fila global → armazenamento. Valores inválidos (`<= 0`) falham na criação do bean/serviço.

| Propriedade | Default | HTTP / código |
|---|---:|---|
| `app.limits.max-active-runs-per-user` | 1 | `409 ACTIVE_RUN_LIMIT_REACHED` (conta runs `queued`/`running` do dono) |
| `app.limits.max-queue-size` | 10 | `429 QUEUE_FULL` (conta `queued` globais) |
| `app.limits.max-storage-bytes-per-user` | 262144000 (250 MiB) | `409 STORAGE_LIMIT_REACHED` |
| `app.ingestion.enabled` | `true` | `503 INGESTION_DISABLED` (kill switch; ownership antes; runs já aceitos drenam) |

- **Uso de armazenamento:** soma dos bytes regulares (sem seguir symlinks) em `snapshots/<id>/`, `tmp/ingest` dos snapshots do dono e artefatos de `runs/` referenciados por `analysis_artifact`; ZIP exige `uso + tamanho do upload ≤ limite`, GitHub exige `uso < limite` (tarball só é conhecido após download). Rejeição de ZIP remove o staging já gravado.
- **Kill switch:** `IngestionAvailability` centraliza a checagem da ingestão e registra `WARN` sem dados do usuário/payload. O kill switch de IA `app.ai.enabled` (F7b1/F7b2; default `false`, checado após ownership/validação) responde `503 AI_DISABLED` em `POST /api/runs/{runId}/explanations` e `POST /api/runs/{runId}/questions`; `GET /api/runs/{runId}/ai/status` retorna 200 com `enabled=false` sem chamar provedor; erros/ordem completos em [ia.md §6](ia.md#6-consentimento-quotas-orçamento-e-kill-switch).

### 6.8 Retenção, limpeza e órfãos (F3e-2)

| Propriedade | Default | Contrato |
|---|---:|---|
| `app.cleanup.enabled` | `true` (`false` em `application-test.yml`) | Liga/desliga o scheduler de limpeza; `RunCleanupService.cleanupExpired(Instant)` fica chamável manualmente/testes. |
| `app.cleanup.interval-ms` | 3600000 | Intervalo do scheduler (`@Scheduled`); deve ser positivo. |
| `app.cleanup.failed-run-retention` | 24h | TTL de runs `failed`/`cancelled`; deve ser positivo. |

`cleanupExpired(now)` calcula `cutoff = now - failed-run-retention` e, em transação com `FOR UPDATE SKIP LOCKED`: apaga runs `failed`/`cancelled` com `finished_at < cutoff` (cascata de modelo/artefato/cobertura/diagnósticos) e apaga o `snapshot` associado somente se não restar nenhum outro run (`NOT EXISTS`). Depois remove do volume `runs/<runId>`, `tmp/worker/<runId>`, `snapshots/<snapshotId>` e staging do snapshot. A varredura de órfãos remove entradas com UUID sem referência/ativo (ou staging de snapshot que não esteja `pending` com run `queued`/`running`) quando a mtime é anterior ao `cutoff`: `tmp/worker`, `tmp/ingest`, `runs/` e `snapshots/`; entradas ativas/recentes, snapshots compartilhados por run `succeeded` e runs `queued`/`running`/`succeeded` são preservados. Falhas de volume são logadas sem detalhes e não interrompem a limpeza; o resultado retorna contagens de runs/snapshots/órfãos removidos. O scheduler chama a limpeza e registra `ERROR` com classe da exceção em falha inesperada.

## 7. Ownership e isolamento

- **Runs (`/api/runs/{runId}/**`):** exigem sessão; a posse é resolvida por `analysis_run → snapshot → project.owner_id = usuário`. Run ausente **ou de terceiro** → 404 `RUN_NOT_FOUND`, antes de qualquer verificação de status ou recurso interno; o dono de run não `succeeded` recebe 409 `RUN_NOT_SUCCEEDED` nas rotas F2 e 200 em `/status`.
- **Projetos:** lista/criação/exclusão usam o dono da sessão; projeto de terceiro responde 404 `PROJECT_NOT_FOUND` mesmo existindo.
- **Anônimo:** `/api/**` responde 401 `UNAUTHENTICATED`; ficam públicos apenas `/actuator/health`, `/actuator/info` e, conforme o perfil, rotas de login/callback.
- **Ordem de checagem:** autenticação (filtro) → ownership (serviço) → existência/status/validação do recurso. Não há distinção observável entre recurso inexistente e de terceiro.

## 8. Erros de plataforma (ADR-0013)

Envelope `{"error":{"code":"...","message":"..."}}`; mensagens em pt-BR, códigos estáveis em inglês, sem stacktrace/SQL/fonte/segredo/cookie:

| Status | Código | Quando |
|---|---|---|
| 401 | `UNAUTHENTICATED` | `/api/**` sem sessão/autenticação; falha no login OAuth; principal inválido. |
| 403 | `CSRF_INVALID` | Token CSRF ausente/inválido em método mutante (inclui logout/projetos). |
| 403 | `FORBIDDEN` | Fallback de negação de acesso que não seja CSRF (sem papéis no MVP). |
| 400 | `INVALID_PARAMETER` | UUID/JSON/nome/limites/parâmetros obrigatórios inválidos. |
| 404 | `PROJECT_NOT_FOUND` | Projeto ausente ou de terceiro. |
| 409 | `PROJECT_LIMIT_REACHED` | Sexto projeto do mesmo usuário. |
| 409 | `ACTIVE_RUN_LIMIT_REACHED` | Usuário já tem o máximo de runs ativos (`queued`/`running`) na submissão. |
| 429 | `QUEUE_FULL` | Fila global de runs `queued` atingiu `max-queue-size`. |
| 409 | `STORAGE_LIMIT_REACHED` | Uso de armazenamento do usuário excederia o teto na submissão. |
| 503 | `INGESTION_DISABLED` | `app.ingestion.enabled=false` (kill switch) na submissão. |
| 400/404/409/429/502/503 | erros de IA (`AI_DISABLED`, `AI_CONSENT_REQUIRED`, `AI_QUOTA_EXCEEDED`, `AI_BUDGET_EXCEEDED`, `AI_PROVIDER_FAILED`, `FINDING_NOT_FOUND` etc.) | Contrato e precedência em [ia.md §6–§7](ia.md#6-consentimento-quotas-orçamento-e-kill-switch); auth/CSRF/ownership do dono antecedem a checagem de IA. |
| 404/409 | `RUN_NOT_FOUND` / `RUN_NOT_SUCCEEDED` / `RUN_NOT_CANCELLABLE` | Contrato de consulta/ownership da F2 documentado em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d); `/status` é 200 para o dono em qualquer status; `POST /cancel` retorna `RUN_NOT_FOUND` (404), `RUN_NOT_CANCELLABLE` (409 em succeeded/failed) e 200/202 nos demais (§6.4). |
| 500 | `INTERNAL_ERROR` | Exceção não tratada; log só com classe/requestId, sem detalhes para o cliente. |

Erros de execução do worker/ingestão não são respostas HTTP de submissão: ficam em `analysis_run.error_code/error_message` e são observáveis via `GET /api/runs/{runId}/status` (Tabela §6.3 e §6.6). Eventos de ciclo de vida, limpeza e kill switch são registrados em log JSON conforme [observabilidade.md](../qualidade/observabilidade.md).

## 9. Schema e testes críticos

- **Migração `V4__run_lifecycle.sql` (F3e-1):** adiciona `cancelled` ao CHECK de `analysis_run.status`, cria `heartbeat_at` e `cancel_requested_at` (nullable) e o índice `(status, finished_at)` para retenção; `AnalysisRun` mapeia os campos e `AnalysisRunRepository.findByIdForUpdate` usa lock pessimista na publicação. **F3e-2 não cria schema/migração**; usa o índice de V4 para a retenção. `model v0`/`facts v0` não mudam.
- **`PlatformIntegrationTest`:** login local cria/atualiza `app_user` e sessão JDBC (atributos persistidos), cookie/CSRF, logout invalida sessão; projetos validam nome/limite 5, isolamento entre dois usuários, exclusão cascata + diretórios; `GET /api/projects/{projectId}` lista runs do dono em ordem estável (origem/snapshot/status/estágio/progresso/erro/timestamps) e 404 para terceiro; `GET /api/account/limits` retorna uso/limites próprios e 401 anônimo; anônimo 401 e terceiro 404 em todos os endpoints de run, dono vê 409 nas rotas F2 e 200 em `/status` para run `queued`.
- **`ProductionSecurityProfileTest`:** perfil `prod` sem beans de login local, cookie `Secure`/`HttpOnly`/`SameSite=Lax`, redirect Google configurado e `/api/auth/me` anônimo 401.
- **`GoogleOAuth2UserServiceTest`:** mapeamento `sub/email/name` para conta/principal e rejeição de userinfo sem `sub`.
- **Fila/worker (F3d/F3e-1):** `RunStateServiceIntegrationTest` cobre claim FIFO/atômico, `SKIP LOCKED` com transação concorrente, `updateStage` só em `running`, heartbeat e `shouldStop`; `RunQueueIntegrationTest` cobre ZIP/GitHub via API → worker Java real → `succeeded`/modelo/artefato, falhas de ingestão/worker → `failed` sem modelo, limpeza de `tmp/worker` e `/status` owner-only (401/404/400); `WorkerProcessRunnerTest` cobre jar real em fixture, argumentos fixos, ambiente sanitizado, stdin fechado, timeout, cancelamento real/heartbeat, jar/ambiente ausentes, exit ≠ 0, saída >64 MiB e cleanup; `RunExecutionServiceTest`/`RunQueueWorkerTest` cobrem estágios, ramos de falha/cancelamento, logs de ciclo de vida sem payload, retorno `processNext()` e scheduler aguardando recovery; `RunLifecycleIntegrationTest` cobre `POST /cancel` (queued/running real/idempotente/terminal/ownership/CSRF), morte do subprocesso e recuperação de `running` com cleanup de parciais; `PersistenceIntegrationTest` cobre publicação abortada por cancelamento (`RUN_CANCELLED`/`cancelled`) e `markFailed` protegido.
- **Limites/limpeza (F3e-2):** `SubmissionQuotaServiceTest` valida configurações; `SubmissionQuotaIntegrationTest` cobre 1 run ativo/usuário (ZIP/GitHub), fila global cheia (429) e armazenamento (409) com limpeza de staging; `IngestionKillSwitchIntegrationTest` cobre 503 `INGESTION_DISABLED` após auth/ownership/CSRF; `RunCleanupServiceIntegrationTest` cobre cutoff 24 h, snapshots compartilhados preservados, cascata de artefato, remoção de runs/staging/diretórios, órfãos antigos/recentes, preservação de ativos/succeeded e validação de `now`; `CleanupSchedulerTest` cobre scheduler e configuração inválida.
- **`ApiIntegrationTest`:** contrato F2 continua verde autenticado como dono; `ApiExceptionHandlerTest` cobre envelope 400/409/500.
- **JaCoCo:** bundle ≥70%, `com.mirante.api` ≥60%, `com.mirante.platform` ≥60%, `com.mirante.ingestion` ≥60% e `com.mirante.queue` ≥60% no `verify`.
