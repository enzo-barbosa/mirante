---
status: ativo
dono: arquitetura
atualizado: 2026-12-23
revisar_quando: uma fronteira de componente, a stack ou um invariante arquitetural mudar
---

# Arquitetura — Visão geral

Dono dos **componentes, fronteiras, stack e invariantes** do sistema. O porquê de cada escolha estrutural e as alternativas descartadas moram nos ADRs (ver [índice](../README.md) e [ADR-0002](../adr/0002-stack-e-empacotamento.md), [ADR-0003](../adr/0003-arquitetura-modular-workers.md)); o contrato de dados mora em [modelo-arquitetural.md](modelo-arquitetural.md). Status atual: [estado.md](../estado.md).

## Forma do sistema

Monólito modular **Spring Boot** que serve a SPA, orquestra as análises e guarda o modelo canônico no **PostgreSQL 17**; snapshots e artefatos de fatos ficam em **volume**; os analisadores rodam como **workers em subprocessos isolados** (Java e Node/TS), invocados pelo orquestrador. Sem broker, sem banco de grafo, sem banco vetorial, sem microsserviços.

```mermaid
flowchart LR
  U[Usuário] -->|HTTPS| SPA[SPA React]
  SPA -->|"/api (mesma origem)"| APP[Backend Spring Boot]
  GH[GitHub API / tarball] --> APP
  APP --> PG[(PostgreSQL 17)]
  APP --> VOL[(Volume: snapshots e artefatos)]
  APP -->|subprocesso isolado| WJ[Worker Java]
  APP -->|subprocesso isolado| WT[Worker TS]
  WJ -->|facts.json| VOL
  WT -->|facts.json| VOL
  APP -.->|"F7: contexto + ferramentas"| IA[Camada de IA] -.-> LLM[Provedor OpenAI-compatible]
```

Em produção (F9), o SPA é servido pelo backend na mesma origem, atrás do Caddy do host (subdomínio próprio); em desenvolvimento, o Vite faz proxy de `/api` para o backend. A camada de IA é a última fase de produto (F7) e só existe como consumidora do modelo.

## Componentes e responsabilidades

| Componente | Responsabilidade | Não faz |
|---|---|---|
| `backend/` (Spring Boot) | API REST, contas/sessão/CSRF, orquestrador e fila no banco (`analysis_run`), ingestão ZIP/GitHub, validação de contratos, correlação, persistência, regras, orquestração da IA | Não executa código do projeto analisado; não contém regra de UI nem prompt solto |
| `workers/java/` (F2) | Lê o snapshot (Java/Spring/SQL/config allowlist), extrai estrutura/resolve chamadas/heurísticas e emite `facts.json` com evidência, cobertura e diagnósticos; contrato em [analisadores.md](analisadores.md) | Não correlaciona, não acessa banco/rede, não recebe segredos do servidor |
| `workers/ts/` (F5) | Lê o snapshot (TS/TSX) via TypeScript Compiler API e emite `facts.json` | Idem |
| `frontend/` (SPA React) | Dashboard, submissão, visões do grafo/fluxo, achados, busca, painel de evidência, explicações da IA | Não calcula projeções de grafo nem valida citação |
| `contracts/` | JSON Schemas versionados (modelo v0 e fatos v0) | Não é cópia de DTO de UI |
| `scripts/gate-local.sh`, `scripts/check-*` e `.github/workflows/ci.yml` | Gate obrigatório: contratos/config, docs, backend + worker Java, frontend; o CI roda os mesmos scripts em jobs paralelos | Não faz deploy, build de imagem nem scan de imagem (F9) |
| `docs/` | Memória e contratos do projeto ([matriz de autoridade](../README.md)) | Não registra sessão de IA |

Os documentos de domínio nascem com a fase (ver [roadmap](../roadmap.md)): `analisadores`, `correlacao`, `persistencia` (F2); `plataforma` (F3a), `ingestao` (F3b–F3c); `visualizacao` (F4); `regras-desempenho` (F6); `ia` (F7); `operacao` (F9); `plataforma`, `ingestao` e `visualizacao` já existem, os demais nascem nas fases indicadas.

## Stack

| Item | Escolha | Quem detalha |
|---|---|---|
| Linguagem/runtime backend | Java 21, Spring Boot 4.2.0, Maven Wrapper | [ADR-0002](../adr/0002-stack-e-empacotamento.md) |
| Frontend | React 19, Vite 6.4, TypeScript 5.7 (`strict`) | ADR-0002 |
| Worker TS | Node 24 + TypeScript Compiler API | ADR-0002, ADR-0003 |
| Banco | PostgreSQL 17 (`postgres:17-alpine`), sem pgvector no MVP | [ADR-0005](../adr/0005-persistencia-e-consulta.md) |
| Armazenamento de arquivos | Volume local (snapshots e artefatos), caminho relativo; root configurável | ADR-0005 |
| Empacotamento | Docker multi-stage: build Java + build SPA → imagem única JRE 21 + Node 24; Compose separado | ADR-0002 |
| Ferramenta de banco | pgAdmin apenas opcional em dev (`--profile tools`) | ADR-0002 |

## Fluxo de uma análise

1. **Ingestão:** usuário envia ZIP ou URL pública do GitHub; a API valida limites e cria `Snapshot` e `AnalysisRun` enfileirado. O worker único reivindica o run `queued` (`FOR UPDATE SKIP LOCKED`) e faz a extração segura no estágio `ingesting` (detalhe em `ingestao.md` e `plataforma.md`, F3).
2. **Fatos:** workers Java/TS leem o snapshot somente leitura e gravam `facts.json` versionados no volume (estágio `parsing`).
3. **Correlação:** o backend transforma fatos em modelo canônico — nós, relações, fluxos DAG (cache derivado), cobertura e diagnósticos (estágio `correlating`).
4. **Regras:** motor determinístico lê modelo + fatos e emite achados versionados (estágio `applying_rules`).
5. **Publicação:** o modelo do run é gravado numa transação atômica e o run vira `succeeded` (estágio `publishing`); consultas só leem runs concluídos.
6. **Leitura/IA:** API e UI consultam projeções do modelo; a IA (F7) monta contexto seletivo e cita evidências — nunca escreve no modelo.

## Invariantes arquiteturais

1. **Núcleo determinístico manda; IA é consumidora.** Parsing, correlação, fluxos, regras e severidade não passam por LLM. A IA só interpreta/explica com citação validada e fica desligada por padrão até existir chave configurada.
2. **Análise é source-only e não executa código do projeto analisado.** Sem build, script, hook, annotation processor ou instalação de dependências; workers não herdam segredos do servidor e não fazem chamadas de rede.
3. **`AnalysisRun` é imutável após publicada.** Só `status`, `stage`, `progress`, `error_*`, `summary` e timestamps evoluem durante a execução; reanálise cria novo run. Fluxos, visões por nível e sumário são derivados/caches.
4. **PostgreSQL é o sistema de registro do modelo; volume guarda arquivos.** Caminhos são relativos; o modelo referencia evidência por `path` + span, nunca duplica código.
5. **Propriedade e isolamento.** Todo recurso pertence a um projeto com `owner_id`; autorização acontece no serviço; recurso de terceiro responde 404. Sem RLS no MVP.
6. **Recursos são finitos e explícitos.** Fila no banco, um worker, uma análise executando por vez, uma ativa por usuário, limites num bloco de configuração documentado; ingestão e IA têm kill switch.
7. **Vocabulário e idioma.** Docs/UI em pt-BR com termos do [glossário](../glossario.md); schema/API/código em inglês; valores de enum em inglês.
8. **Complexidade proibida sem gatilho:** broker, Redis, banco de grafo, banco vetorial, microserviços, multi-agente, Kubernetes. Se um gatilho aparecer, vira ADR novo.
9. **Operação desde o primeiro commit:** log JSON estruturado com `requestId`, `/actuator/health` sem detalhes ([observabilidade](../qualidade/observabilidade.md)).
10. **Tudo é versionado e rastreável:** `AnalysisRun` grava versão do schema do modelo, dos adapters, da correlação e do ruleset; ADRs registram decisões estruturais; `estado.md` registra o que existe hoje.

A fronteira de segurança (código não confiável, segredos, autenticação, XSS, prompt injection) está em [qualidade/seguranca.md](../qualidade/seguranca.md).
