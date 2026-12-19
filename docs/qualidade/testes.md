---
status: ativo
dono: testes
atualizado: 2026-12-19
revisar_quando: uma fase introduzir novo tipo de artefato a validar ou uma retrospectiva mostrar lacuna de verificação
---

# Qualidade — Testes e validação

Dono da **estratégia de verificação, corpus, fixtures e gate**. Metas de sucesso do produto moram em [produto.md](../produto.md); critérios de saída de fase em [roadmap.md](../roadmap.md); este arquivo diz **como** cada tipo de coisa é provado. Status atual em [estado.md](../estado.md).

## 1. Gate obrigatório

O gate tem duas pontas com os mesmos checks:

- **Local:** `./scripts/gate-local.sh` chama, nesta ordem: `scripts/check-contracts.sh` (JSON Schemas válidos + `docker compose --env-file .env.example config -q`), `node scripts/check-docs.mjs` (frontmatter de `docs/` exceto ADRs/análises + links relativos), `scripts/check-backend.sh` (`./mvnw -B -q verify`) e `scripts/check-frontend.sh` (lint, Vitest, build; as dependências são instaladas antes se preciso).
- **Remoto:** `.github/workflows/ci.yml` roda os mesmos scripts em jobs paralelos `contracts`, `docs`, `backend` (Java 21 Temurin) e `frontend` (Node 24 + cache npm). Detalhes de gatilhos, permissões, pinagem, varreduras e proteção da `main` moram em [processo.md](../processo.md) § CI e proteção da `main`.

A saída real do gate local e o resultado do CI vão no corpo do PR. O gate é obrigatório mesmo em projeto solo; o CI é o gate de merge. Se uma checagem nova nascer, ela entra nos scripts `check-*` junto do primeiro artefato que verifica — e as duas pontas a herdam.

**Estado em F0–F1:** backend tem teste de contexto/carregamento, smoke de `/actuator/health`, unidade do filtro de request id e sanidade dos schemas de modelo e de fatos; frontend tem teste de renderização do esqueleto; documentação tem verificação de frontmatter e links relativos; o CI roda esses checks e as varreduras de segurança (`gitleaks`, Trivy fs, CodeQL) com Dependabot ativo, e a `main` exige os 8 checks obrigatórios via ruleset. Não há teste de produto porque não há produto ainda.

## 2. Camadas de verificação

| Camada | O que cobre | Regras | Onde nasce |
|---|---|---|---|
| **Unitário backend** | Regras, transformações, resolutores, utilitários; Mockito quando houver colaborador | Sem banco, rede ou LLM real; determinístico | F2 |
| **Contrato / schema** | JSON Schema do modelo v0 e de fatos; paridade registro de regras ↔ doc dono ↔ testes; relação kind/erro documentado | Fixture válida passa, fixture inválida falha; enum novo sem doc quebra teste | F0 (sanidade) → F1/F2 (validação real) |
| **Fixtures e golden de análise** | Adapters e correlação sobre recortes sintéticos e da Editalux | Saída de fatos/modelo comparada com golden; positivos **e negativos** (o que não pode virar nó/aresta/achado) | F1/F2 |
| **Integração backend** | API, persistência, publicação atômica, fluxos, autorização, fila/ingestão | PostgreSQL real (container/Testcontainers), migrations Flyway reais; auth simulada só no perfil de teste; sons de rede proibidos | F2/F3 |
| **Worker isolado** | Worker Java (F2) e TS (F5) chamados pela CLI sobre workspace de fixture | Saída JSON validada contra schema; determinística (mesma entrada + versão = mesma saída); sem rede/segredos no ambiente | F2/F5 |
| **E2E de UI** | Jornada crítica: login de teste → projeto → análise semeada → visão geral → fluxo → passo/evidência → achado → âncora | Playwright sobre fixture de análise semeada; sem parse real no caminho de UI | F4 |
| **Segurança** | ZIP malicioso (path traversal, symlink, zip bomb), URL GitHub inválida/SSRF, isolamento cross-user, XSS, prompt injection, citação inválida | Casos negativos explícitos; recurso de terceiro sempre 404; código analisado nunca executa | F3/F6/F7 |
| **Avaliação de IA** | Conjunto-ouro de perguntas/análises com evidências esperadas; validade de citação; entidades inexistentes; custo | Nunca em teste unitário; roda separada e opt-in com modelo real; registra modelo, prompt e custo | F7 |
| **Desempenho** | Análise da Editalux, consulta de vizinhança, render do fluxo, layout | Metas em [produto.md](../produto.md), medidas em teste/benchmark datado e recalibradas em F1/F4/F8 | F1/F4/F8 |

## 3. Corpus-ouro: Editalux

- O repositório da Editalux (Java 21/Spring Boot, React 19/Vite, migrations PostgreSQL) é o **corpus de referência** para validar extração, correlação, fluxos e regras.
- Recortes e fixtures derivados da Editalux ficam versionados em `src/test/resources`/fixtures do worker, sem segredos e sem dependência de rede durante o teste.
- Ground truth é auditoria manual registrada: endpoints (20 controllers na referência), entidades→tabelas, chamadas HTTP do frontend, fluxos de três operações reais (ex.: mensagem de chat, busca, criação de Radar), achados esperados por regra.
- Toda divergência entre saída e ground truth vira **fixture negativa ou issue**; não se "ajusta o golden" para fazer passar sem decisão registrada.

## 4. Regras de teste

- **Regressão primeiro:** bug corrigido ou comportamento novo vem com teste que falharia antes (ou fixture que falha na versão anterior).
- **Regra e analisador:** sempre casos positivos, negativos e de borda; o caso negativo é tão obrigatório quanto o positivo (ex.: endpoint paginado não pode gerar `PERF-004`; chamada dependente não pode gerar `PERF-003`).
- **Determinismo:** sem relógio/aleatoriedade/sono em teste; quando tempo importar, injetar `Clock`; ordenação de saída estável; nunca depender de ordem de paralelismo.
- **Sem rede e sem LLM real** em teste unitário, de integração ou no gate. Chamada a modelo real só na avaliação opt-in de F7 ou em teste manual documentado.
- **Migrations reais:** integração roda Flyway contra PostgreSQL real; `ddl-auto=validate`; nada de H2 no lugar de PostgreSQL para JSONB/CTE/full-text.
- **Banco por teste:** cada classe de integração usa banco/transação isolada e limpa o que criou; dados de teste nunca tocam o Postgres de desenvolvimento (`mirante` na 5435).
- **Cobertura:** metas numéricas por pacote entram neste doc **quando o primeiro módulo de domínio nascer** (F2), antes do código correspondente; são aferidas por automação (JaCoCo/Vitest), nunca digitadas à mão. Baixar meta exige ADR.
- **Testes também são documentação:** cada doc de domínio lista os testes críticos que provam suas regras (ou um mapa no doc dono), como a Editalux faz com seu doc de testes.
- **Documentação de contrato é testável:** schema válido, relation kind/regra/código de erro documentado e presente no registro/código; link relativo quebrado ou frontmatter inválido em `docs/` falha em `scripts/check-docs.mjs` (job `docs`).

## 5. O que ainda não existe (e nasce com a fase)

- F1: validação real dos schemas, fixtures do spike (descartáveis), relatório de benchmark.
- F2: testes de fatos/modelo da Editalux, integração da API e do banco, metas de cobertura.
- F3: testes de fila/ingestão/segurança e isolamento.
- F4: Playwright, acessibilidade básica, teste de desempenho do grafo.
- F6: fixtures de todas as regras `PERF-001`…`PERF-005` e revisão manual do corpus.
- F7: conjunto-ouro e avaliação de IA.
- F8: smoke de deploy, backup/restore e pipeline de publicação.
