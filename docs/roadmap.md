---
status: ativo
dono: roadmap
atualizado: 2026-12-23
revisar_quando: mudar a ordem, o escopo ou os critérios de saída de uma fase
---

# Roadmap — Mirante

Este arquivo é o **mapa de execução**: ordem das fases, escopo dentro/fora, o que ler antes de cada uma, critérios de saída e quais documentos nascem nela. Detalhe de contrato mora no doc dono; status de implementação mora só em [estado.md](estado.md). Aqui não há checkbox de progresso.

**Regra de entrega:** WIP = 1 — uma tarefa por vez, uma branch curta e um PR por tarefa (ver [processo.md](processo.md)). Tarefas e critérios detalhados vivem nas Issues/Milestones do GitHub; este roadmap é o guarda-chuva. Os documentos de domínio listados como "nascem" só existem a partir da fase correspondente.

**Marcos:** F0–F6 entregam o **MVP determinístico demonstrável**; F7 entrega a **camada de IA (MVP-2)**; F8 entrega a **experiência do produto e análise ampliada de monorepo**; F9 publica o MVP completo na VPS.

---

## F0 — Fundação

**Objetivo:** repositório, método, decisões, contratos e esqueletos prontos para começar pelo risco certo.
**Escopo:** docs fundacionais, ADRs 0001–0011, glossário, JSON Schema do modelo v0, templates de issue/PR, `LICENSE` MIT, `AGENTS.md`, `README.md`, `.env.example`, `.nvmrc`, `.gitignore`, esqueletos `backend/` (Spring Boot + Maven Wrapper, log estruturado, request id, health) e `frontend/` (Vite + React + TS strict), `docker-compose.yml` (PostgreSQL 17 + pgAdmin opcional), `scripts/gate-local.sh`. Backlog em GitHub Issues/Milestones, não em `docs/tarefas/`.
**Ler antes:** não se aplica (é o bootstrap; todas as decisões estão nos ADRs 0001–0011).
**Documentos/contratos que nascem:** este roadmap, `produto.md`, `estado.md`, `processo.md`, `agentes.md`, `glossario.md`, `docs/README.md`, `arquitetura/visao-geral.md`, `arquitetura/modelo-arquitetural.md`, `qualidade/{testes,seguranca,observabilidade}.md`, ADRs 0001–0011, `contracts/schemas/model/v0/model.schema.json`.
**Critérios de saída:** docs e ADRs revisados; `./scripts/gate-local.sh` verde (contratos, backend, frontend); branch/PR de F0 mergeados; `estado.md` refletindo a fundação.

## F0.1 — CI público e proteção da `main` (incremento de F0)

**Objetivo:** gate remoto no GitHub Actions (repositório público: minutos padrão e code scanning gratuitos), varreduras de segurança e `main` protegida.
**Escopo:** scripts `check-*` reutilizados pelo gate local e pelos jobs; `ci.yml` (contratos/config, docs, backend, frontend) com actions pinadas por SHA; `gitleaks.yml`, `trivy.yml` (`fs`), `codeql.yml` (java-kotlin + javascript-typescript) e `dependabot.yml`; badge do CI; proteção da `main` (PR, checks obrigatórios, branch atualizada, sem force-push/bypass) e postura do Actions (aprovação de forks/colaboradores externos, token read-only). Sem `paths-ignore` no CI obrigatório. Imagem Docker, Trivy image e deploy continuam em F9.
**Ler antes:** [processo.md](processo.md) § CI e proteção da `main`, [qualidade/testes.md](qualidade/testes.md), [estado.md](estado.md), ADR-0011.
**Documentos que nascem/atualizam:** `processo.md` (§ CI e proteção da `main`), `qualidade/testes.md`, `agentes.md`, `README.md`, `.github/PULL_REQUEST_TEMPLATE.md`, este roadmap, `estado.md`.
**Critérios de saída:** três PRs verdes (CI base → varreduras/dependabot → proteção/settings); checks obrigatórios ativos na `main`; `estado.md` atualizado; nenhum segredo em workflow.

## F1 — Spike de extração na Editalux

**Objetivo:** decidir com números como ler Java/Spring e React/TS e provar que os fluxos essenciais são reconstruíveis.
**Escopo:** spike timeboxed sobre a Editalux comparando **JavaParser + SymbolSolver (source-only) × Eclipse JDT** (taxa de chamadas internas resolvidas, endpoints, injeção, entidades/relacionamentos, Lombok, tempo/memória, esforço) e validando o **TypeScript Compiler API** (componentes, funções de serviço, chamadas HTTP, aliases/wrappers). Esboçar os fluxos de três operações reais (ex.: envio de mensagem no chat, busca e criação de Radar) com saltos resolvidos ou `unresolved`. Código do spike é descartado.
**Ler antes:** [produto.md](produto.md), [arquitetura/modelo-arquitetural.md](arquitetura/modelo-arquitetural.md), [glossario.md](glossario.md), [qualidade/testes.md](qualidade/testes.md), ADR-0003, ADR-0004.
**Documentos que nascem:** snapshot datado em `docs/analises/`, ADR de decisão do parser/runtime Java, contrato de fatos v0 em `contracts/`.
**Critérios de saída:** números registrados e revisados; ADR do parser aceito; fluxos das três operações esboçados; nenhum código de spike promovido a produção; orçamentos de desempenho do produto recalibrados se necessário.

## F2 — Pipeline Java/Spring ponta a ponta (sem UI)

**Objetivo:** dado um snapshot fixture da Editalux, produzir e persistir o modelo canônico do backend e responder consultas de fluxo pela API.
**Escopo:** worker Java conforme F1; fatos v0; correlação backend (módulos, camadas, estereótipos, endpoints, injeção, dispatch por interface, repositórios, entidades/relacionamentos, tabelas via migrations, configuração allowlist, chamadas externas, fronteiras async); persistência PostgreSQL + volumes; flow builder backend; API de consulta (visão geral por módulo, vizinhança, detalhe, fluxo, busca, achado vazio); cobertura e diagnósticos.
**Ler antes:** ADR-0003, ADR-0004, ADR-0005; [modelo-arquitetural.md](arquitetura/modelo-arquitetural.md); [glossario.md](glossario.md); [qualidade/testes.md](qualidade/testes.md).
**Documentos que nascem:** `arquitetura/analisadores.md`, `arquitetura/correlacao.md`, `arquitetura/persistencia.md`; JSON Schema de fatos v0; fixtures/golden da Editalux.
**Critérios de saída:** modelo da Editalux persistido com cobertura registrada; endpoints, entidades→tabelas e fluxos backend consultáveis pela API; testes de schema, fixtures e integração verdes; nenhuma consulta vê run parcial (publicação atômica).

## F3 — Plataforma mínima

**Objetivo:** uma pessoa consegue entrar com Google, enviar ZIP ou repositório público do GitHub e acompanhar a análise até o fim, com isolamento e limites.
**Escopo:** login Google OIDC, sessão no servidor (Spring Session JDBC), CSRF, `app_user`, propriedade por projeto; quotas e limites iniciais; fila no banco com um worker (1 análise global, 1 ativa por usuário, fila máxima), progresso por estágio, cancelamento, recuperação após crash, limpeza de temporários/órfãos; ingestão ZIP (extração manual segura) e GitHub público (API + tarball com allowlist); catálogo de erros; kill switches; exclusão em cascata.
**Ler antes:** ADR-0008, ADR-0009; `processo.md`; [qualidade/seguranca.md](qualidade/seguranca.md); [testes.md](qualidade/testes.md); [modelo-arquitetural.md](arquitetura/modelo-arquitetural.md).
**Documentos que nascem:** `arquitetura/plataforma.md`, `arquitetura/ingestao.md`.
**Critérios de saída:** dois usuários isolados em testes (404 para recurso de terceiro); fluxo real de ZIP e de URL pública do GitHub até análise concluída; limites, fila, cancelamento e recuperação após crash funcionando; testes de segurança de ZIP/SSRF/isolamento verdes.

## F4 — Frontend explorador v1

**Objetivo:** transformar o modelo em um mapa navegável e utilizável.
**Escopo:** login Google/dashboard/projeto/submissão com estágios e cancelamento; visão geral (módulos + destinos agregados + card de cobertura); mapa do módulo; exploração por expansão progressiva; fluxo da operação (DAG em camadas, caminho principal, ramificações, `async`, `inferred`/`unresolved`, badges de achado, lista textual equivalente); busca global; painel de nó; gaveta de código; URL como estado navegável; estados vazio/carregando/erro/truncado. React Flow + ELK em Web Worker, layout determinístico; sem diff, visões salvas, exportação ou compartilhamento público.
**Ler antes:** ADR-0010; [produto.md](produto.md); [modelo-arquitetural.md](arquitetura/modelo-arquitetural.md); [qualidade/seguranca.md](qualidade/seguranca.md); [testes.md](qualidade/testes.md).
**Documentos que nascem:** `arquitetura/visualizacao.md`, `qualidade/acessibilidade.md`; análise datada do spike de desempenho (React Flow × Cytoscape, se necessário).
**Critérios de saída:** jornada E2E pela UI sobre análise semeada; orçamento de desempenho do grafo validado no recorte da Editalux; estados e acessibilidade básica cobertos; URLs profundas funcionando.

## F5 — Adapter TypeScript/React + vínculo cross-stack

**Objetivo:** enxergar a operação desde a tela do frontend até o banco/serviço externo.
**Escopo:** entregue em duas fatias sequenciais (WIP=1). **F5a:** worker Node/TS (TypeScript Compiler API 5.7.3) source-only com contrato em `analisadores.md` §7, `facts v0` de TS (`ui_component`, funções/hooks de topo, `renders` resolvidos, `HttpCallFact` literal/template/dynamic, rotas literais como metadado, cobertura e diagnósticos), fixtures/golden sintéticos, testes/cobertura ≥75%, gate local/CI e docs; sem mudança de backend, frontend, worker Java, schema ou ADR. **F5b:** correlação multi-fatos (Java+TS), vínculo frontend↔backend com candidatos e confiança, origem de frontend nos fluxos ponta a ponta, chamadas não vinculadas/ambíguas visíveis na UI e na cobertura.
**Ler antes:** ADR-0003, ADR-0004, ADR-0009, ADR-0010; `analisadores.md`, `correlacao.md`, `visualizacao.md`; [testes.md](qualidade/testes.md).
**Documentos que nascem:** F5a atualiza analisadores/testes/processo/estado; F5b atualiza correlação/visualização; fixtures/golden de TS.
**Critérios de saída:** **F5a:** fixture TS sintético extraído deterministicamente (golden), worker TS no gate local/CI com cobertura ≥75% de linhas e docs donos atualizados. **F5b:** três operações da Editalux com fluxo ponta a ponta completo ou lacuna explícita; cobertura de vínculo registrada; testes de fixtures TS e de ambiguidade verdes.

## F6 — Regras de desempenho e achados

**Objetivo:** entregar os achados conservadores com evidência e verificação, fechando o MVP determinístico.
**Escopo:** motor determinístico de regras; `PERF-001` a `PERF-005`; amplificadores como fatos de contexto; persistência e fingerprint de achados; UI de lista/detalhe com âncoras, evidências, premissas, verificação, recomendação e refutação; badges no grafo/fluxo; testes positivos/negativos e paridade registro↔doc.
**Ler antes:** ADR-0006; [modelo-arquitetural.md](arquitetura/modelo-arquitetural.md); `correlacao.md`, `persistencia.md`, `visualizacao.md`; [testes.md](qualidade/testes.md).
**Documentos que nascem:** `arquitetura/regras-desempenho.md` (catálogo, contrato de achado, política anti-falso-positivo).
**Critérios de saída:** todos os achados emitidos na Editalux revisados manualmente; nenhum sem evidência completa; fixtures negativas verdes; UI navega do achado à âncora e à evidência → **MVP determinístico demonstrável**.

## F7 — Camada de IA (MVP-2)

**Objetivo:** explicar e responder perguntas sobre a análise sem nunca inventar fato.
**Escopo:** cliente LLM OpenAI-compatible configurável por ambiente; context builder seletivo (modelo + fluxos + achados + trechos por span) com orçamento de tokens; ferramentas read-only e limitadas; respostas estruturadas com afirmações + IDs de evidência validados no servidor; explicações de módulo/fluxo/achado e perguntas livres; quota por usuário, teto global de orçamento, registro de uso/custo, consentimento/transparência, kill switch; avaliação em conjunto-ouro; IA desligada por padrão até chave configurada.
**Ler antes:** ADR-0007; [modelo-arquitetural.md](arquitetura/modelo-arquitetural.md); `analisadores.md`, `regras-desempenho.md`, `visualizacao.md`; [seguranca.md](qualidade/seguranca.md); [testes.md](qualidade/testes.md).
**Documentos que nascem:** `arquitetura/ia.md` (contrato de contexto, ferramentas, prompts, validação, custo e consentimento).
**Critérios de saída:** 100% das citações válidas no conjunto-ouro; nenhuma afirmação sem evidência; IA desligável sem afetar o determinístico; custo por interação registrado; testes de prompt injection e de dados não confiáveis verdes.

## F8 — Experiência do produto e análise ampliada de monorepo

**Objetivo:** tornar o produto intuitivo, visualmente consistente e capaz de analisar o próprio Mirante e monorepos reais antes da publicação.
**Escopo:** entregue em fatias sequenciais (WIP=1). **F8a:** análise ampliada de monorepo/multi-workspace (Maven multi-módulo/agregadores/POMs aninhados e múltiplos workspaces React/TS) com ADR-0017, fixtures/goldens e autoanálise do Mirante. **F8b:** design system com tokens, tema claro/escuro, shell, login, dashboard e projeto (submissão/lista de análises). **F8c:** análise/arquitetura/visão geral/grafos com densidade controlada, legenda, estados vazios, mapa do módulo e fluxos legíveis. **F8d:** achados/evidência/IA, copy pt-BR, responsividade, acessibilidade, jornadas E2E e demo oficial usando o Mirante (e Editalux quando disponível).
**Ler antes:** ADR-0009, ADR-0010, ADR-0012, ADR-0017; `analisadores.md`, `correlacao.md`, `visualizacao.md`, `acessibilidade.md`, `testes.md`.
**Documentos que nascem:** ADR-0017 (monorepo/multi-workspace), atualização de `analisadores.md`/`correlacao.md`/`visualizacao.md`/`acessibilidade.md` para múltiplos módulos e design system; `arquitetura/operacao.md` fica para F9.
**Critérios de saída:** Mirante analisa a si mesmo com backend e frontend; monorepo sintético cobre Maven multi-módulo e múltiplos workspaces TS; UI com tema claro/escuro, navegação e estados revisados; jornadas E2E verdes; gate local/CI verdes.

## F9 — Publicação, segurança e operação

**Objetivo:** colocar o MVP no ar na VPS compartilhada com a Editalux, com operação previsível e isolada.
**Escopo:** hardening final; imagem Docker multi-stage com JRE 21 + Node 24 + SPA servida pelo backend; Compose de produção em projeto/rede/volume próprios (Postgres não publica porta); Caddy no host com subdomínio/HTTPS; backups on-site e runbook; build e scan da imagem no pipeline de publicação (o CI de qualidade já roda desde F0.1); calibração dos limites e recursos para não afetar a Editalux; seed de demonstração; revisão de README/LICENSE/CONTRIBUTING/SECURITY; docs e estado finais.
**Ler antes:** ADR-0001, ADR-0002, ADR-0008, ADR-0009; [seguranca.md](qualidade/seguranca.md); [observabilidade.md](qualidade/observabilidade.md); `plataforma.md`, `ingestao.md`, `operacao.md`.
**Documentos que nascem:** `arquitetura/operacao.md` (deploy, backup, runbook, limites de produção, monitoramento).
**Critérios de saída:** aplicação acessível no domínio; Editalux intacta sob carga de análise; checklist de segurança e teste de backup/restore validados; pipeline remoto e runbook verdes; demo semeada; `estado.md` final do MVP.

---

## Depois do MVP (sem fase aberta)

Cada item só vira fase se aparecer gatilho explícito, registrado em ADR/roadmap:

- **Diff arquitetural entre versões** (mesmo projeto, runs distintas) — gatilho: uso real pedir comparação entre snapshots.
- **Overlay de runtime/OpenTelemetry** — gatilho: dados de execução disponíveis; entra como fonte separada mapeada por chaves de nó/aresta, nunca misturada ao estático. Categoria `hipotese` passa a existir.
- **Busca híbrida/vetorial** — gatilho: avaliação da IA mostrar misses semânticos; usar `pgvector` no mesmo PostgreSQL, não banco novo.
- **Mais regras** (índice, cache, async, timeout, duplicidade, over-fetch) — gatilho: regras atuais estáveis e dados/runtime para reduzir falso positivo.
- **GitHub privado/OAuth, outras stacks (Gradle, backend Node, Next.js), times/billing, exportação/relatórios, reanálise agendada, CLI/desktop** — sem fase; só com decisão nova.
