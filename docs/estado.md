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
| Análise Java/Spring, correlação backend, persistência e API de consulta | F2 | parcial | **F2a:** worker Java estrutural source-only em `workers/java/` (CLI, fat jar, `facts v0`, fixtures sintéticos, gate/CI, JaCoCo ≥75%) — [analisadores.md](arquitetura/analisadores.md); F2b–F2d planejados |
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
- O worker Java (F2a) emite `facts v0` estruturais (módulo, tipos, funções, endpoints literais, hierarquia, DI, tabelas de migrations e `maps_to`); resolução de chamadas e heurísticas (F2b), correlação/fluxos/persistência (F2c) e API de consulta (F2d) ainda não existem.
- A resolução semântica source-only do JavaParser é parcial no codebase da Editalux: 66,4% das chamadas totais e 67,5% das com receptor do projeto (implícitas: 78,4%); Lombok, CRUD herdado de Spring Data, assinaturas com tipos externos e logging ficam explicitamente `unresolved`. Nos métodos dos 3 fluxos traçados, 87,4% das chamadas resolveram (ADR-0012, `Aceita com ressalva`). O contrato `facts v0` é provisório.

## Decisões em aberto

Nenhuma bloqueia F0–F2. As decisões pós-spike/calibração estão registradas nos ADRs correspondentes e serão fechadas com novo ADR:

- **Resolução semântica em F2:** implementar heurísticas determinísticas para Lombok, Spring Data herdado, assinaturas com tipos externos e logging — as categorias medidas no spike; se a cobertura continuar insuficiente para fluxos/regras, novo ADR avalia classpath via Maven Resolver sem executar build (ADR-0012).
- **Biblioteca de grafo:** React Flow + ELK é a escolha inicial (ADR-0010); o spike de F4 valida o orçamento de desempenho e Cytoscape é o fallback apenas do modo grafo, se necessário.
- **Números iniciais:** limites da plataforma (ADR-0008) e orçamentos de desempenho ([produto.md](produto.md)) são metas calibráveis em F1 e F8.
- **Consentimento, cotas e provedor de IA:** direção em ADR-0007; o contrato detalhado nasce com `arquitetura/ia.md` em F7.
