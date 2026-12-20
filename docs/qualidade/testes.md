---
status: ativo
dono: testes
atualizado: 2026-12-20
revisar_quando: uma fase introduzir novo tipo de artefato a validar ou uma retrospectiva mostrar lacuna de verificação
---

# Qualidade — Testes e validação

Dono da **estratégia de verificação, corpus, fixtures e gate**. Metas de sucesso do produto moram em [produto.md](../produto.md); critérios de saída de fase em [roadmap.md](../roadmap.md); este arquivo diz **como** cada tipo de coisa é provado. Status atual em [estado.md](../estado.md).

## 1. Gate obrigatório

O gate tem duas pontas com os mesmos checks:

- **Local:** `./scripts/gate-local.sh` chama, nesta ordem: `scripts/check-contracts.sh` (JSON Schemas válidos + `docker compose --env-file .env.example config -q`), `node scripts/check-docs.mjs` (frontmatter de `docs/` exceto ADRs/análises + links relativos), `scripts/check-worker-java.sh` (`./mvnw -B -q verify` em `workers/java/` com JaCoCo ≥75% + smoke do fat jar em fixture), `scripts/check-backend.sh` (`./mvnw -B -q verify` com JaCoCo ≥70%, integração PostgreSQL via Testcontainers `postgres:17-alpine` e uso do jar real do worker; exige Docker daemon e falha com aviso claro se `workers/java/target/mirante-java-worker.jar` não existir) e `scripts/check-frontend.sh` (lint, Vitest, build; dependências instaladas antes se preciso). A ordem worker→backend existe porque os testes de integração da fila executam o fat jar real; `./mvnw verify` direto no backend exige o jar previamente construído (`cd workers/java && ./mvnw -q -DskipTests package`).
- **Remoto:** `.github/workflows/ci.yml` roda os mesmos scripts em jobs paralelos `contracts`, `docs`, `backend` (Java 21 Temurin; Docker/Testcontainers no runner, cache Maven nos dois `pom.xml`, `check-worker-java.sh` antes de `check-backend.sh`) e `frontend` (Node 24 + cache npm). Detalhes de gatilhos, permissões, pinagem, varreduras e proteção da `main` moram em [processo.md](../processo.md) § CI e proteção da `main`.

A saída real do gate local e o resultado do CI vão no corpo do PR. O gate é obrigatório mesmo em projeto solo; o CI é o gate de merge. Se uma checagem nova nascer, ela entra nos scripts `check-*` junto do primeiro artefato que verifica — e as duas pontas a herdam.

**Estado em F0–F4b:** backend tem testes de contexto/health/request id, sanidade/validação dos schemas de modelo/fatos, correlação/fluxos (unitários + golden validado contra `model v0`), integração real com PostgreSQL 17 via Testcontainers (`Flyway` + `ddl-auto=validate`, pipeline→modelo/fluxos/artefatos/cobertura persistidos e consultáveis em SQL, busca `pg_trgm`, rollback atômico, falhas, cascata), **API HTTP com servidor real** (`RANDOM_PORT`, Testcontainers e snapshot sintético) cobrindo rotas, filtros/limites, busca, snippet seguro e erros 400/404/409/500 sem vazamento, **autenticação/sessão/CSRF/ownership/projetos** (F3a), **ingestão ZIP** (F3b), **ingestão GitHub público** (F3c), **fila/worker Java real/estágios/status** (F3d), **cancelamento/heartbeat/recuperação** (F3e-1), **quotas/kill switch/retenção/limpeza/observabilidade** (F3e-2), **APIs de apoio da UI** (`GET /api/projects/{id}`, `GET /api/account/limits`, F4a) e **projeções de navegação** (`/overview` estendido e `/module-map`, F4b); **161 testes, 0 falhas; JaCoCo 93,1% no bundle, 97,4% em `com.mirante.api`, 94,8% em `com.mirante.platform`, 86,6% em `com.mirante.ingestion` e 94,4% em `com.mirante.queue`**, com metas ≥70%/≥60%/≥60%/≥60%/≥60% no gate; o worker Java tem testes unitários e de fixture (positivos/negativos) para extração estrutural, resolução/heurísticas versionadas, chamadas externas/config allowlist, `reads`/`writes`, cobertura, determinismo byte-a-byte, CLI e limites de segurança, com JaCoCo ≥75%; o frontend tem **37 testes** Vitest + Testing Library em 8 arquivos (cliente HTTP/CSRF/erros/sinal/abort, roteador/URL, formatadores, query de arquitetura, layout determinístico/ELK, acumulação/limites de exploração, GraphCanvas com worker/fallback e jornada de login/dashboard/projetos/ZIP/GitHub/run/cancelamento/abas/visão geral/mapa do módulo/painel/evidência em texto puro/exploração/busca/404) e build; documentação tem verificação de frontmatter e links relativos; o CI roda esses checks e as varreduras de segurança (`gitleaks`, Trivy fs, CodeQL) com Dependabot ativo, e a `main` exige os 8 checks obrigatórios via ruleset. Ainda não há fluxo DAG/lista textual, acessibilidade formal/Playwright/performance (F4c), TS/F5, regras/F6, IA/F7 nem deploy/F8.

## 2. Camadas de verificação

| Camada | O que cobre | Regras | Onde nasce |
|---|---|---|---|
| **Unitário backend** | Regras, transformações, correlacionadores, flow builder, validação de parâmetros, snippet/caminhos/limites, extrator ZIP, URL GitHub/SSRF, extrator `.tar.gz`/limites/diagnósticos, transporte JDK local, sanitização de nome, mapeamento Google/principal, tratamento de erro, runner do worker (jar real/fake, ambiente, timeout, saída/limpeza/cancelamento/heartbeat), orquestração de estágios/falhas/cancelamento/logs, fila/scheduler aguardando recovery, quota/limites, cleanup/scheduler, utilitários; Mockito quando houver colaborador | Sem banco, rede externa ou LLM real; determinístico (subprocesso real só sobre fixture/jar local/fake) | F2/F3 |
| **Contrato / schema** | JSON Schema do modelo v0 e de fatos (validação real de fatos e modelo/golden no backend); paridade registro de regras ↔ doc dono ↔ testes; relação kind/erro documentado | Fixture válida passa, fixture inválida falha; enum novo sem doc quebra teste | F0 (sanidade) → F1/F2 (validação real) |
| **Fixtures e golden de análise** | Adapters e correlação sobre recortes sintéticos e da Editalux | Saída de fatos/modelo comparada com golden; positivos **e negativos** (o que não pode virar nó/aresta/achado) | F1/F2 |
| **Integração backend** | API HTTP real (`RANDOM_PORT`), upload ZIP/multipart, submissão GitHub/JSON, tarball com transporte falso, persistência, publicação atômica, fluxos, snippet, projeções `/overview`/`/module-map`, sessão/CSRF/ownership/projetos, fila (`SKIP LOCKED`/FIFO), worker Java real/fake, cancelamento/morte de subprocesso, recuperação após crash, quotas/kill switch, retenção/limpeza de 24 h e fluxo ponta a ponta | PostgreSQL real (Testcontainers `postgres:17-alpine`), Flyway/`ddl-auto=validate`; snapshot sintético em volume temporário; login simulado só em `local`/`test` (e perfil `prod` testado sem ele); sem H2 | F2/F3 |
| **Worker isolado** | Worker Java (F2) e TS (F5) chamados pela CLI sobre workspace de fixture | Saída JSON validada contra schema; determinística (mesma entrada + versão = mesma saída); sem rede/segredos no ambiente | F2/F5 |
| **Unitário/componentes frontend** | Cliente HTTP (CSRF/erros/401/204/multipart/query/sinal/abort), roteador/URL/History API/query de arquitetura, formatadores, layout determinístico/ELK/fallback, GraphCanvas em worker, acumulação/limites de exploração, login, dashboard/quotas/projetos, projeto/submissão, run/polling/cancelamento/abas, visão geral/mapa do módulo/painel/evidência em texto puro/exploração/busca, estados de erro/truncado e rotas | Vitest + Testing Library, `fetch` mockado, jsdom (Worker/ResizeObserver controlados); sem backend/rede | F4 |
| **E2E de UI** | Jornada crítica: login de teste → projeto → análise semeada → visão geral → fluxo → passo/evidência → achado → âncora | Playwright sobre fixture de análise semeada; sem parse real no caminho de UI | F4c |
| **Segurança** | Snippet (path traversal/absoluto/symlink/UTF-8/limites); sessão/CSRF/cookies, login simulado ausente em `prod`, ownership cross-user (inclui `/status` e `/cancel`); ZIP (traversal/absoluto/`\`/symlink/especial/corrompido/zip bomb/limites/nested); GitHub (URL/SSRF/redirects/porta/userinfo/query/tarball 20 MiB/LFS/tar traversal/symlink/especial); worker (sem shell/ambiente sanitizado/timeout/saída limitada/cancelamento/limpeza); quotas/kill switch/retenção (limites, 503, cleanup sem seguir symlink); XSS, prompt injection, citação inválida | Casos negativos explícitos; recurso de terceiro sempre 404; código analisado nunca executa | F2d/F3a/F3b/F3c/F3d/F3e-1/F3e-2/F6/F7 |
| **Avaliação de IA** | Conjunto-ouro de perguntas/análises com evidências esperadas; validade de citação; entidades inexistentes; custo | Nunca em teste unitário; roda separada e opt-in com modelo real; registra modelo, prompt e custo | F7 |
| **Desempenho** | Análise da Editalux, consulta de vizinhança, render do fluxo, layout | Metas em [produto.md](../produto.md), medidas em teste/benchmark datado e recalibradas em F1/F4/F8 | F1/F4/F8 |

## 3. Corpus-ouro: Editalux

- O repositório da Editalux (Java 21/Spring Boot, React 19/Vite, migrations PostgreSQL) é o **corpus de referência** para validar extração, correlação, fluxos e regras.
- Recortes e fixtures sintéticos ficam versionados em `workers/java/src/test/resources/fixtures` (`spring-demo`, `negative-cases`, `resolution-demo` e POM/fonte ausentes/inválidos) e `backend/src/test/resources/fixtures` (`facts/backend-fixture.json` + golden `backend-model.json`), sem segredos e sem dependência de rede durante o teste. A Editalux local pode ser usada em verificação manual read-only com números agregados, sem copiar código-fonte para o repositório público.
- Ground truth é auditoria manual registrada: endpoints (20 controllers na referência), entidades→tabelas, chamadas HTTP do frontend, fluxos de três operações reais (ex.: mensagem de chat, busca, criação de Radar), achados esperados por regra.
- A F2b mediu a cobertura pós-heurísticas em análise datada (`docs/analises/2026-12-19-cobertura-f2b.md`), somente agregados; os testes negativos de config garantem que chaves/valores fora da allowlist e URLs com userinfo/query/fragment não vazam no `facts.json`.
- Toda divergência entre saída e ground truth vira **fixture negativa ou issue**; não se "ajusta o golden" para fazer passar sem decisão registrada.

## 4. Regras de teste

- **Regressão primeiro:** bug corrigido ou comportamento novo vem com teste que falharia antes (ou fixture que falha na versão anterior).
- **Regra e analisador:** sempre casos positivos, negativos e de borda; o caso negativo é tão obrigatório quanto o positivo (ex.: endpoint paginado não pode gerar `PERF-004`; chamada dependente não pode gerar `PERF-003`).
- **Determinismo:** sem relógio/aleatoriedade/sono em teste; quando tempo importar, injetar `Clock`; ordenação de saída estável; nunca depender de ordem de paralelismo.
- **Sem rede e sem LLM real** em teste unitário, de integração ou no gate. Chamada a modelo real só na avaliação opt-in de F7 ou em teste manual documentado.
- **Migrations reais:** integração roda Flyway contra PostgreSQL real; `ddl-auto=validate`; nada de H2 no lugar de PostgreSQL para JSONB/CTE/full-text.
- **Banco por teste:** cada classe de integração usa banco/transação isolada e limpa o que criou; dados de teste nunca tocam o Postgres de desenvolvimento (`mirante` na 5435).
- **Cobertura:** metas numéricas por pacote entram neste doc **quando o primeiro módulo de domínio nascer** (F2), antes do código correspondente; são aferidas por automação (JaCoCo/Vitest), nunca digitadas à mão. Baixar meta exige ADR. **Metas iniciais da F2:** worker Java/correlação ≥75% de linhas (JaCoCo no `verify` do worker, ativo desde F2a); persistência/backend ≥70% (JaCoCo no `verify` do backend, ativo em F2c); API/controllers ≥60% no pacote `com.mirante.api` (regra JaCoCo no `verify` do backend, ativa em F2d). **F3a:** plataforma/controllers ≥60% no pacote `com.mirante.platform` (regra JaCoCo no `verify` do backend, ativa em F3a). **F3b:** ingestão/controllers ≥60% no pacote `com.mirante.ingestion` (regra JaCoCo no `verify` do backend, ativa em F3b). **F3d:** fila/worker/orquestração ≥60% no pacote `com.mirante.queue` (regra JaCoCo no `verify` do backend, ativa em F3d).
- **Testes também são documentação:** cada doc de domínio lista os testes críticos que provam suas regras (ou um mapa no doc dono), como a Editalux faz com seu doc de testes.
- **Documentação de contrato é testável:** schema válido, relation kind/regra/código de erro documentado e presente no registro/código; link relativo quebrado ou frontmatter inválido em `docs/` falha em `scripts/check-docs.mjs` (job `docs`).

## 5. O que ainda não existe (e nasce com a fase)

- F3 concluída (F3a–F3e-2), F4a e F4b concluídas.
- F4 continua: F4c (fluxo DAG/lista textual, acessibilidade formal, Playwright E2E, spike de performance).
- F5: fixtures TS/React e vínculo cross-stack ponta a ponta.
- F6: fixtures de todas as regras `PERF-001`…`PERF-005`, endpoints de achados e revisão manual do corpus.
- F7: conjunto-ouro e avaliação de IA.
- F8: smoke de deploy, backup/restore e pipeline de publicação.
