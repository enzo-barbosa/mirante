---
status: ativo
dono: estado
atualizado: 2026-12-19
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
| Análise Java/Spring, correlação backend, persistência e API de consulta | F2 | parcial | **F2a/F2b:** worker Java source-only em `workers/java/` (estrutura + resolução de chamadas/DI/hierarquia, heurísticas versionadas, chamadas externas/async, cobertura e diagnósticos, fixtures sintéticos, gate/CI, JaCoCo ≥75%) — [analisadores.md](arquitetura/analisadores.md), [análise de cobertura F2b](analises/2026-12-19-cobertura-f2b.md); F2c–F2d planejados |
| Contas Google, fila/limites, ingestão ZIP e GitHub público | F3 | planejado | — |
| Frontend explorador (visão geral, módulo, exploração, fluxo, busca, painel) | F4 | planejado | — |
| Adapter React/TS e vínculo cross-stack ponta a ponta | F5 | planejado | — |
| Motor de regras `PERF-001`…`PERF-005` e achados | F6 | planejado | — |
| Camada de IA com citações validadas (MVP-2) | F7 | planejado | — |
| Publicação na VPS, backups, runbook e operação | F8 | planejado | — |

## Limitações conhecidas

- O backend só expõe a linha de base operacional (health, log estruturado, request id); não há endpoint de produto, persistência, migration nem ingestão.
- O frontend é apenas o esqueleto de build/teste; não conversa com o backend.
- O `docker-compose.yml` prepara o PostgreSQL 17 e o pgAdmin opcional, mas o backend ainda não se conecta ao banco.
- Sem Dockerfile de runtime e sem pipeline de deploy (F8); o CI de qualidade (build, testes, docs, contratos), as varreduras (gitleaks, Trivy fs, CodeQL) e a proteção da `main` estão ativos desde F0.1, e o gate local reproduz os checks com `./scripts/gate-local.sh`.
- O worker Java (F2a/F2b) emite `facts v0` com estrutura e resolução source-only de chamadas/construções explícitas em tipos do projeto, heurísticas versionadas (Lombok, `record`, Spring Data CRUD/queries, fallback de receptor, logging ignorado, clientes HTTP/Feign), `reads`/`writes`, `calls_external`, `unresolved` explícitos, diagnósticos e `coverage`; correlação/modelo/fluxos/persistência (F2c) e API de consulta (F2d) ainda não existem.
- **Cobertura pós-heurísticas (F2b, Editalux local):** 4.288 chamadas com receptor do projeto em 8.333 call sites — 2.348 resolvidas por símbolo (54,8% do projeto), 1.902 inferidas (44,4%), **4.250/4.288 = 99,1%** resolvidas+inferidas e 38 (0,9%) `unresolved` explícitos; 213 chamadas de logging ignoradas; no total, 46,4% seguem `unresolved` (bibliotecas/JDK e 13 URLs externas dinâmicas de ambiente, sem inventar `external_service`). A referência de ~85% do ADR-0012 para chamadas internas foi atingida sem classpath; o contrato `facts v0` é provisório.

## Decisões em aberto

Nenhuma bloqueia F0–F2. As decisões pós-spike/calibração estão registradas nos ADRs correspondentes e serão fechadas com novo ADR:

- **Resolução semântica em F2:** as heurísticas determinísticas de Lombok/record/Spring Data/fallback/logging/clientes HTTP foram implementadas em F2b; a medição pós-heurísticas ficou em 99,1% de chamadas com receptor do projeto resolvidas+inferidas (0,9% `unresolved` explícito) e 13 URLs externas dinâmicas — sem ADR de classpath por ora. Reavaliar em F2c se fluxos/regras sofrerem com `unresolved`/`inferred`; qualquer classpath via Maven Resolver (sem executar build) exige ADR novo (ADR-0012).
- **Biblioteca de grafo:** React Flow + ELK é a escolha inicial (ADR-0010); o spike de F4 valida o orçamento de desempenho e Cytoscape é o fallback apenas do modo grafo, se necessário.
- **Números iniciais:** limites da plataforma (ADR-0008) e orçamentos de desempenho ([produto.md](produto.md)) são metas calibráveis em F1 e F8.
- **Consentimento, cotas e provedor de IA:** direção em ADR-0007; o contrato detalhado nasce com `arquitetura/ia.md` em F7.
