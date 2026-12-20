---
status: ativo
dono: estado
atualizado: 2026-12-20
revisar_quando: todo PR que mudar uma capacidade, limitação conhecida ou decisão em aberto
---

# Estado atual — Mirante

Fonte única de status de implementação. O [roadmap](roadmap.md) diz o que está planejado; aqui está o que existe **hoje** e a evidência. Se outro documento divergir sobre status, este arquivo vence e o outro é corrigido.

Estados: `planejado` · `em andamento` · `implementado` · `parcial` (com a lacuna descrita em Limitações).

## Capacidades

| Capacidade | Fase | Estado | Evidência |
|---|---|---|---|
| Fundação documental e técnica (docs, ADRs, contratos v0, templates, esqueletos, Compose, gate) | F0 | implementado | `./scripts/gate-local.sh` verde em 2026-12-19; docs, ADRs 0001–0011, schema v0, esqueletos e Compose versionados |
| CI público (GitHub Actions), varreduras de segurança e proteção da `main` | F0.1 | implementado | F0.1a–c: CI (4 jobs), gitleaks, Trivy fs, CodeQL, Dependabot; ruleset ativo com 8 checks obrigatórios, branch strict e sem bypass; aprovação de forks/colaboradores externos e token read-only |
| Spike de extração na Editalux (JavaParser × JDT, TS Compiler API, 3 fluxos) | F1 | implementado | [análise datada](analises/2026-12-19-spike-extracao.md) + [ADR-0012](adr/0012-parser-java-e-contrato-de-fatos.md) + [`facts` v0](../contracts/schemas/facts/v0/facts.schema.json): JavaParser source-only escolhido (Aceita com ressalva); 77/77 endpoints, 27/27 entidades, 229/262 chamadas resolvidas nos 3 fluxos (87,4%) e 72/72 chamadas HTTP do frontend casadas |
| Análise Java/Spring, correlação backend, persistência e API de consulta | F2 | implementado | **F2a–F2d:** worker Java source-only (estrutura, resolução/heurísticas, externos, cobertura) — [analisadores.md](arquitetura/analisadores.md), [análise F2b](analises/2026-12-19-cobertura-f2b.md); correlação/interface dispatch/fluxos backend — [correlacao.md](arquitetura/correlacao.md); persistência PostgreSQL 17/Flyway/volume/publicação atômica e **API HTTP de consulta** — [persistencia.md](arquitetura/persistencia.md); backend atual com 63 testes, JaCoCo 94,0% (API 97,3%) |
| Contas Google, sessão/CSRF/ownership, projetos, fila/limites e ingestão ZIP/GitHub | F3 | parcial | **F3a:** Google OIDC em prod/default + login simulado `local`/`test`, Spring Session JDBC, cookies/CSRF, `/api/auth/me`, logout POST, CRUD de projetos (limite 5, cascata + volume) e ownership 404 cross-user na API F2 — [plataforma.md](arquitetura/plataforma.md), [ADR-0013](adr/0013-codigos-de-erro-da-api-em-ingles.md); backend 63 testes, JaCoCo 94,0% (`com.mirante.platform` 95,7%); F3b–d (ingestão ZIP/GitHub, fila/worker, cancelamento/quotas/limpeza) planejados |
| Frontend explorador (visão geral, módulo, exploração, fluxo, busca, painel) | F4 | planejado | — |
| Adapter React/TS e vínculo cross-stack ponta a ponta | F5 | planejado | — |
| Motor de regras `PERF-001`…`PERF-005` e achados | F6 | planejado | — |
| Camada de IA com citações validadas (MVP-2) | F7 | planejado | — |
| Publicação na VPS, backups, runbook e operação | F8 | planejado | — |

## Limitações conhecidas

- A API HTTP de consulta (F2d) agora exige sessão e ownership (F3a): anônimo → 401 `UNAUTHENTICATED`, run de terceiro → 404 `RUN_NOT_FOUND`; login Google em prod/default e simulado apenas em `local`/`test`. Ainda não há ingestão, fila, limites de uso/fila, cancelamento nem limpeza de órfãos (F3b–d).
- O frontend é apenas o esqueleto de build/teste; não conversa com o backend.
- O `docker-compose.yml` prepara o PostgreSQL 17 e o pgAdmin opcional; o backend conecta ao banco via `spring.datasource.*` (defaults locais coerentes com o Compose). Testes de integração usam Testcontainers `postgres:17-alpine` e exigem Docker daemon no gate local (o CI tem Docker).
- Sem Dockerfile de runtime e sem pipeline de deploy (F8); o CI de qualidade (build, testes, docs, contratos), as varreduras (gitleaks, Trivy fs, CodeQL) e a proteção da `main` estão ativos desde F0.1, e o gate local reproduz os checks com `./scripts/gate-local.sh`.
- O worker Java (F2a/F2b) emite `facts v0` com estrutura e resolução source-only de chamadas/construções explícitas em tipos do projeto, heurísticas versionadas (Lombok, `record`, Spring Data CRUD/queries, fallback de receptor, logging ignorado, clientes HTTP/Feign), `reads`/`writes`, `calls_external`, `unresolved` explícitos, diagnósticos e `coverage`; correlação/modelo/fluxos/persistência (F2c), API de consulta (F2d) e contas/sessão/ownership/projetos (F3a) existem; ingestão/fila ficam para F3b–d.
- **Cobertura pós-heurísticas (F2b, Editalux local):** 4.288 chamadas com receptor do projeto em 8.333 call sites — 2.348 resolvidas por símbolo (54,8% do projeto), 1.902 inferidas (44,4%), **4.250/4.288 = 99,1%** resolvidas+inferidas e 38 (0,9%) `unresolved` explícitos; 213 chamadas de logging ignoradas; no total, 46,4% seguem `unresolved` (bibliotecas/JDK e 13 URLs externas dinâmicas de ambiente, sem inventar `external_service`). A referência de ~85% do ADR-0012 para chamadas internas foi atingida sem classpath; o contrato `facts v0` é provisório.
- **F2c (correlação/persistência):** pipeline `facts v0 → modelo v0 → fluxos backend → PostgreSQL + volume` implementado sobre fixture sintética, com evidência determinística, layers, `interface-dispatch` v1, cobertura agregada, fluxos com orçamento/ciclos/ramos, publicação atômica com rollback e run `failed` em transação separada; `findings` vazios até F6. Validação manual read-only na Editalux local (agregados, sem persistir): 3.693 nós, 7.020 arestas, 11.822 evidências, 77 fluxos/6.450 passos (11 truncados por orçamento), 18 arestas `interface-dispatch`, modelo válido em `model v0`, ~0,47 s de correlação. Lacunas: ingestão/fila/cancelamento (F3b–d); relacionamentos/colunas entre entidades não existem nos fatos F2b e não são inventados; artefatos órfãos de crash no volume ficam para limpeza F3d; interface dispatch não substitui resolução de beans Spring.
- **F2d (API de consulta):** `/api/runs/{runId}` (resumo+cobertura), `/overview`, `/node`, `/neighbors`, `/flows`, `/flows/detail`, `/search`, `/evidence/{evidenceId}/snippet` e `/findings` implementados em `com.mirante.api` com SQL somente leitura, envelope de erro estável e apenas runs `succeeded`; trecho restrito ao snapshot/`app.storage.root` (caminho relativo canônico, arquivo ≤1 MiB, UTF-8 estrito, 64 KiB de texto); na entrega F2d ainda sem autenticação, agora protegida por sessão/ownership (F3a). Na entrega F2d: **56 testes** no backend (0 falhas), **22 novos** de API/snippet/handler com servidor HTTP real + PostgreSQL 17 Testcontainers + snapshot sintético, casos negativos de path traversal/absoluto/symlink/UTF-8/tamanho/limites/erros; **JaCoCo 93,9%** no bundle e **97,2% em `com.mirante.api`**. Desde a F3a a API exige sessão/ownership; árvore atual: 63 testes, 94,0% no bundle, `com.mirante.api` 97,3% e `com.mirante.platform` 95,7%. `findings` segue vazio até F6; sem UI/ingestão/regras/IA e sem mudança de `model v0`/`facts v0`.
- **F3a (contas/sessão/ownership/projetos):** login Google OIDC em prod/default (env `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET`, sem segredo versionado) e login simulado `POST /api/auth/local-login` somente em `local`/`test`; sessão Spring Session JDBC em `V2` (`app_user.google_sub` único + `spring_session`/`spring_session_attributes`), cookie `SESSION` `HttpOnly`/`SameSite=Lax`/`Secure` fora de local/teste; CSRF `XSRF-TOKEN` + `X-XSRF-TOKEN` em métodos mutantes; `GET /api/auth/me`, `POST /api/auth/logout`; `/api/projects` (listar/criar/excluir, nome 1..80, limite 5 com lock, cascata + volume); API F2 exige sessão e retorna 404 `RUN_NOT_FOUND` para terceiro/ausente e 409 `RUN_NOT_SUCCEEDED` só para o dono. Catálogo de erros em inglês por [ADR-0013](adr/0013-codigos-de-erro-da-api-em-ingles.md). Evidência: **7 testes novos** (`PlatformIntegrationTest` 4, `ProductionSecurityProfileTest` 1, `GoogleOAuth2UserServiceTest` 2), total 63 no backend, 0 falhas; JaCoCo 94,0% (1800/1915 linhas), `com.mirante.platform` 95,7% (247/258) e `com.mirante.api` 97,3%; regras ≥70%/≥60%/≥60% no `verify`. Sem UI, ingestão, fila nem deploy.

## Decisões em aberto

Nenhuma bloqueia F0–F3a. As decisões pós-spike/calibração estão registradas nos ADRs correspondentes e serão fechadas com novo ADR:

- **Resolução semântica em F2:** as heurísticas determinísticas de Lombok/record/Spring Data/fallback/logging/clientes HTTP foram implementadas em F2b; a medição pós-heurísticas ficou em 99,1% de chamadas com receptor do projeto resolvidas+inferidas (0,9% `unresolved` explícito) e 13 URLs externas dinâmicas — sem ADR de classpath por ora. A F2d manteve a consulta sem classpath; reavaliar em F6 quando regras rodarem sobre a Editalux (qualquer classpath via Maven Resolver, sem executar build, exige ADR novo — ADR-0012).
- **Biblioteca de grafo:** React Flow + ELK é a escolha inicial (ADR-0010); o spike de F4 valida o orçamento de desempenho e Cytoscape é o fallback apenas do modo grafo, se necessário.
- **Números iniciais:** limites da plataforma (ADR-0008) e orçamentos de desempenho ([produto.md](produto.md)) são metas calibráveis em F1 e F8.
- **Consentimento, cotas e provedor de IA:** direção em ADR-0007; o contrato detalhado nasce com `arquitetura/ia.md` em F7.
