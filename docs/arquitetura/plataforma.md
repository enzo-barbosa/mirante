---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar autenticação, sessão, CSRF, perfis de login, ownership, API de projetos, fila/worker/estágios/progresso, API de status ou catálogo de erros de plataforma
---

# Arquitetura — Plataforma: contas, sessão, CSRF, projetos, fila e worker

Dono do contrato de **contas Google, sessão no servidor, CSRF, perfis de login, ownership, API de projetos (F3a) e fila/worker/estágios/progresso/status da análise (F3d)**. A decisão está no [ADR-0008](../adr/0008-contas-fila-e-limites.md); a nomenclatura dos códigos de erro, no [ADR-0013](../adr/0013-codigos-de-erro-da-api-em-ingles.md); schema/persistência em [persistencia.md](persistencia.md); ingestão em [ingestao.md](ingestao.md). Status em [estado.md](../estado.md).

## 1. Fronteira

- **Contrato F3a:** login Google OIDC em produção/default; login simulado restrito a `local`/`test`; sessão no PostgreSQL via Spring Session JDBC; cookie `HttpOnly`/`SameSite=Lax`/`Secure` (fora de `local`/`test`); CSRF em cookie + header; `GET /api/auth/me`, `POST /api/auth/logout`; CRUD de projetos (limite 5/usuário); ownership em todos os endpoints `/api/runs/{runId}/**`.
- **Contrato F3d:** fila no banco (`analysis_run`), worker único, estágios/progresso, execução de ingestão pendente, worker Java em subprocesso isolado e publicação atômica até `succeeded`/`failed`; `GET /api/runs/{runId}/status` permite ao dono acompanhar qualquer status.
- **Explicitamente fora da F3d:** cancelamento, heartbeat, recuperação após crash, quotas de usuário/armazenamento/fila, retenção/limpeza periódica e kill switches (F3e); GitHub privado/token; UI, regras e IA. O estágio `applying_rules` é pass-through sem regras até F6.
- **Sem RLS, papéis administrativos ou times:** o dono do projeto é o usuário da sessão; autorização acontece no serviço.

## 2. Perfis, OAuth e configuração

- **Produção/default:** `spring.profiles.default=prod` em `application.yml`; o perfil `prod`/default usa somente Google OIDC (`application-prod.yml`). Exige `GOOGLE_CLIENT_ID` e `GOOGLE_CLIENT_SECRET` via ambiente (sem defaults, sem segredo versionado; placeholders em `.env.example`). Sem fallback para login simulado: o endpoint e o controller local não são registrados fora de `local`/`test`.
- **Local/teste:** `SPRING_PROFILES_ACTIVE=local` (ou `test` nos testes) habilita `POST /api/auth/local-login` por `@Profile({"local","test"})`; não há chamada de rede ao Google. Cookie de sessão usa `Secure=false` apenas nesses perfis, para HTTP local.
- **Google OIDC:** escopos `openid email profile`; endpoints explícitos de autorização, token, userinfo e JWK do Google em `application-prod.yml` (sem discovery de rede no boot). Login bem-sucedido redireciona para `app.auth.success-redirect-url` (default `/api/auth/me`). Falha de autenticação → 401 no envelope de erro.
- **Mapeamento de conta:** o atributo `sub` do Google é a identidade (`app_user.google_sub`, único). `email` é normalizado (trim/minúsculas) e `display_name` é opcional; login por `sub` existente atualiza email e, se enviado, nome; ausente cria `AppUser` com UUID. `google_sub` é nullable apenas para linhas legadas/testes diretos; todo login Google/local grava um `sub` (`local:<email>` no login simulado).
- **Worker:** `app.worker.*` (defaults e validação na §6.2); o jar do worker é `workers/java/target/mirante-java-worker.jar` (build em `workers/java/`).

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
| `POST /api/projects` | Body `{"name"}`; `name` sofre trim, exige 1..80 caracteres sem controle; 201 `ProjectView`. Limite de **5 projetos por usuário** (com lock da linha do usuário na criação) → 409 `PROJECT_LIMIT_REACHED`. |
| `DELETE /api/projects/{projectId}` | Dono → 204; projeto ausente ou de terceiro → 404 `PROJECT_NOT_FOUND`. A exclusão apaga em cascata no banco (snapshots/runs/modelo/artefatos/cobertura) e remove `snapshots/<snapshotId>`, `runs/<runId>` e `tmp/worker/<runId>` do volume após o commit; falha de volume é registrada sem detalhes e o órfão entra na limpeza da F3e. |

`createdAt` é serializado em ISO-8601 UTC. UUID inválido/JSON malformado/nome inválido → 400 `INVALID_PARAMETER`.

## 6. Fila, worker e execução (F3d)

### 6.1 Fila e estágios

A fila é a própria tabela `analysis_run`; não há broker, Redis ou fila em memória.

| Situação | `status` | `stage` | `progress` | Contrato |
|---|---|---|---:|---|
| Submissão | `queued` | `queued` | 0 | `POST /snapshots/zip`/`github` cria snapshot `pending` + run; nada executa até o claim. |
| Claim | `running` | `ingesting` | 10 | Transação curta escolhe o próximo `queued` em ordem `(created_at, id)` com `FOR UPDATE SKIP LOCKED`, marca `running`, grava `started_at` (`COALESCE`), limpa `error_*`/`finished_at` e confirma antes do trabalho externo. |
| Ingestão | `running` | `ingesting` | 10 | Snapshot `pending`: chama `SnapshotIngestionService` (ZIP) ou `GitHubIngestionService` (GitHub) pelo `source_type`; snapshot `ready` é aceito sem reingestão; ausência/status inválido/fonte desconhecida → `INGESTION_FAILED`. |
| Fatos | `running` | `parsing` | 30 | Executa o worker Java em subprocesso sobre o snapshot; saída `facts.json` em `tmp/worker/<runId>/`. |
| Correlação | `running` | `correlating` | 55 | `AnalysisPipelineService.prepare` valida fatos, correlaciona, gera fluxos e grava o artefato de fatos. |
| Regras | `running` | `applying_rules` | 75 | Pass-through sem regras até F6. |
| Publicação | `running` | `publishing` | 90 | Publicação atômica do modelo/fluxos/cobertura/artefato e atualização do run. |
| Sucesso | `succeeded` | `published` | 100 | `versions`/`summary` preenchidos, `error_*` nulos, `finished_at`; consultas F2 liberadas. |
| Falha | `failed` | `failed` | mantido | `error_code`/`error_message` sanitizada, `finished_at`; sem modelo parcial; artefato recém-gravado é removido. |

- **Worker único:** `RunQueueWorker.processNext()` é `synchronized`, reivindica e executa no máximo um run por chamada e retorna `true` se havia run; o scheduler `@Scheduled(fixedDelayString="${app.worker.poll-interval-ms:1000}")` chama `processNext()`. `FOR UPDATE SKIP LOCKED` também impede dois processos/instâncias de reivindicarem o mesmo run.
- **Atualização de estágio:** `RunStateService.updateStage` só altera linhas com `status='running'`; run já finalizado ignora atualizações tardias. O claim é confirmado antes da ingestão/worker; não há transação aberta durante subprocesso ou rede.
- **Testes:** com `app.worker.enabled=false` o scheduler não é registrado; os testes chamam `processNext()` manualmente para execução determinística.

### 6.2 Configuração `app.worker`

| Propriedade | Default | Contrato |
|---|---|---|
| `enabled` | `true` (`false` em `application-test.yml`) | Liga/desliga o scheduler; `processNext()` continua disponível para chamada manual/testes. |
| `java-jar` | `../workers/java/target/mirante-java-worker.jar` | Caminho do fat jar do worker Java; resolvido relativo ao diretório de execução do backend. Pode ser sobrescrito por `APP_WORKER_JAVA_JAR` (ambiente) ou propriedade Spring. |
| `timeout` | `5m` | Tempo máximo do subprocesso; deve ser positivo (inválido falha na criação do bean). |
| `max-heap` | `768m` | Valor passado em `-Xmx`; formato `^[1-9][0-9]{0,4}[mMgG]$` (inválido falha na criação do bean). |
| `poll-interval-ms` | `1000` | Intervalo do scheduler entre chamadas a `processNext()`. |

### 6.3 Subprocesso do worker Java e falhas

- **Comando fixo, sem shell:** `<java do JVM atual> -Xmx<max-heap> -jar <java-jar> --root <app.storage.root>/snapshots/<snapshotId> --output <app.storage.root>/tmp/worker/<runId>/facts.json`.
- **Ambiente e streams:** diretório de trabalho `tmp/worker/<runId>`; `ProcessBuilder.environment()` é limpo e recebe apenas `LANG=C.UTF-8` e `LC_ALL=C.UTF-8` (sem banco, OAuth, GitHub, LLM ou qualquer segredo); `stdin` é fechado; `stdout`/`stderr` são descartados (`DISCARD`), sem log de conteúdo/fonte.
- **Limites e cleanup:** timeout expirado chama `destroyForcibly` e gera `WORKER_TIMEOUT`; saída deve ser arquivo regular (sem seguir symlink), com conteúdo UTF-8 ≤ 64 MiB (`ARTIFACT_TOO_LARGE` acima; ausência/erro/tipo inválido → `WORKER_FAILED`); jar/snapshot ausente, exit ≠ 0 ou falha de execução/leitura → `WORKER_FAILED`; `tmp/worker/<runId>` é removido em sucesso e falha.
- **Pipeline reutilizado:** `AnalysisPipelineService.prepare` faz validação/correlação/fluxos/gravação do artefato; `publishPrepared` chama `ModelPublicationService.publish` e remove o artefato se a publicação falhar; `AnalysisPipelineService.run` permanece compatível com o fluxo F2. Em erro de publicação o `ModelPublicationService` marca o run `failed` com `PUBLICATION_FAILED` sem duplicar marcação; exceções inesperadas removem o artefato preparado e gravam `PIPELINE_FAILED`.
- **Códigos de falha do run:** catálogo em [persistencia.md §6](persistencia.md#6-publicação-atômica-rollback-e-versões) (inclui `WORKER_FAILED`, `WORKER_TIMEOUT`, `ARTIFACT_TOO_LARGE`, `FACTS_INVALID`, `CORRELATION_INVALID_REFERENCE`, `ARTIFACT_*`, `PUBLICATION_FAILED`, `PIPELINE_FAILED`, `INGESTION_FAILED`); falhas específicas de ZIP/GitHub preservam o código estável de [ingestao.md §5](ingestao.md#5-catálogo-de-erros-de-ingestão-adr-0013). `error_message` é sanitizada (≤300 caracteres, sem controles) e nunca contém stacktrace, SQL, fonte, caminho absoluto ou segredo.

### 6.4 Status da análise

`GET /api/runs/{runId}/status` expõe ao **dono** o status de execução em qualquer estado (`queued`, `running`, `succeeded`, `failed`), com estágio, progresso, erro estruturado e timestamps; o contrato de rota, DTO e precedência de erros está em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d). As demais rotas `/api/runs/{runId}/**` continuam exigindo `succeeded` (`409 RUN_NOT_SUCCEEDED` para o dono de run não publicado).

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
| 404/409 | `RUN_NOT_FOUND` / `RUN_NOT_SUCCEEDED` | Contrato de consulta/ownership da F2 documentado em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d); `/status` é 200 para o dono em qualquer status. |
| 500 | `INTERNAL_ERROR` | Exceção não tratada; log só com classe/requestId, sem detalhes para o cliente. |

Erros de execução do worker/ingestão não são respostas HTTP de submissão: ficam em `analysis_run.error_code/error_message` e são observáveis via `GET /api/runs/{runId}/status` (Tabela §6.3 e §6.4).

## 9. Schema e testes críticos

- **Migração:** a F3d não cria schema/migração; usa colunas já existentes de `analysis_run` (`status`/`stage`/`progress`/`error_*`/timestamps). `model v0`/`facts v0` não mudam.
- **`PlatformIntegrationTest`:** login local cria/atualiza `app_user` e sessão JDBC (atributos persistidos), cookie/CSRF, logout invalida sessão; projetos validam nome/limite 5, isolamento entre dois usuários, exclusão cascata + diretórios; anônimo 401 e terceiro 404 em todos os endpoints de run, dono vê 409 nas rotas F2 e 200 em `/status` para run `queued`.
- **`ProductionSecurityProfileTest`:** perfil `prod` sem beans de login local, cookie `Secure`/`HttpOnly`/`SameSite=Lax`, redirect Google configurado e `/api/auth/me` anônimo 401.
- **`GoogleOAuth2UserServiceTest`:** mapeamento `sub/email/name` para conta/principal e rejeição de userinfo sem `sub`.
- **Fila/worker (F3d):** `RunStateServiceIntegrationTest` cobre claim FIFO/atômico, `SKIP LOCKED` com transação concorrente e `updateStage` só em `running`; `RunQueueIntegrationTest` cobre ZIP/GitHub via API → worker Java real → `succeeded`/modelo/artefato, falhas de ingestão/worker → `failed` sem modelo, limpeza de `tmp/worker` e `/status` owner-only (401/404/400); `WorkerProcessRunnerTest` cobre jar real em fixture, argumentos fixos, ambiente sanitizado, stdin fechado, timeout, jar/ambiente ausentes, exit ≠ 0, saída >64 MiB e cleanup; `RunExecutionServiceTest`/`RunQueueWorkerTest` cobrem estágios, ramos de falha, retorno `processNext()` e scheduler.
- **`ApiIntegrationTest`:** contrato F2 continua verde autenticado como dono; `ApiExceptionHandlerTest` cobre envelope 400/409/500.
- **JaCoCo:** bundle ≥70%, `com.mirante.api` ≥60%, `com.mirante.platform` ≥60%, `com.mirante.ingestion` ≥60% e `com.mirante.queue` ≥60% no `verify`.
