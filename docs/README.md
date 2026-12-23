---
status: ativo
dono: documentacao
atualizado: 2026-12-23
revisar_quando: um documento dono nascer, morrer ou um fato mudar de dono
---

# Documentação — Mirante

Este é o **mapa técnico** e a **matriz de autoridade** do projeto. O [README da raiz](../README.md) é a vitrine; este arquivo diz onde cada fato mora. Regra central: **cada fato tem um único dono**; quando um fato aparece em outro lugar, é resumo ou link — o detalhe nunca é duplicado.

## Matriz de autoridade

| Fato | Dono único | Onde não repetir o detalhe |
|---|---|---|
| Problema, público, proposta, princípios, perímetro e métricas do MVP, não-objetivos | [produto.md](produto.md) | roadmap, README |
| Ordem das fases, escopo in/out, "Ler antes", critérios de saída, docs que nascem por fase, itens pós-MVP | [roadmap.md](roadmap.md) | estado, produto, README |
| Status atual por capacidade, limitações conhecidas, decisões em aberto | [estado.md](estado.md) | demais docs não afirmam status de implementação |
| Git/PR, commits, WIP=1, Issues/Milestones, CI/GitHub Actions, varreduras, proteção da `main`, DoD, ADRs, revisão, retrospectiva | [processo.md](processo.md) | agentes, docs de domínio |
| Workflow assistido por IA, pacote de tarefa (DoR), critérios de parada, disciplina de evidência, guardrails do agente | [agentes.md](agentes.md) | processo (só aponta), AGENTS.md (resumo) |
| Vocabulário canônico, sinônimos proibidos, mapeamento schema (inglês) ↔ docs/UI (pt-BR) | [glossario.md](glossario.md) | todos os demais |
| Componentes, fronteiras, stack, invariantes e fluxo de dados da arquitetura | [arquitetura/visao-geral.md](arquitetura/visao-geral.md) | README, ADRs (só a razão) |
| Contrato semântico do modelo: nós, relações, fluxos, achados, evidência, derivação, confiança, versão | [arquitetura/modelo-arquitetural.md](arquitetura/modelo-arquitetural.md) + [contracts/schemas/model/v0/](../contracts/schemas/model/v0/) | demais docs citam o contrato, não o redefinem |
| Extração, resolução e cobertura dos workers Java/Spring e TypeScript/React: layout, limites, chaves, fatos v0 (inclui `ruleFacts`), heurísticas, chamadas/externos, componentes/hooks/renders/httpCalls/rotas, cobertura e diagnósticos | [arquitetura/analisadores.md](arquitetura/analisadores.md) + [`facts` v0](../contracts/schemas/facts/v0/facts.schema.json) | estado (status), modelo (semântica do modelo), testes (gate) |
| Correlação multi-fatos `facts v0 → modelo v0` (evidências, layers backend/frontend, interface dispatch, `http-call-binding`, cobertura agregada) e fluxos backend/e2e (algoritmo/orçamentos) | [arquitetura/correlacao.md](arquitetura/correlacao.md) | modelo (semântica do modelo), analisadores (fatos), persistência (schema) |
| Regras determinísticas `PERF-001`…`PERF-005`, registro/`rulesetVersion`, confiança, fingerprints, templates e diagnósticos/cobertura do motor | [arquitetura/regras-desempenho.md](arquitetura/regras-desempenho.md) + [ADR-0006](adr/0006-regras-desempenho-e-achados.md) | persistência (gravação/API), modelo (Finding), estado (status) |
| Camada de IA: `Explanation`, contexto seletivo/manifesto, redaction, ferramentas read-only, prompts, validação de citações, provedor, consentimento, quotas/orçamento e avaliação | [arquitetura/ia.md](arquitetura/ia.md) + [schema `Explanation` v0](../contracts/schemas/ai/v0/explanation.schema.json) + [ADR-0007](adr/0007-camada-ia-e-recuperacao.md)/[ADR-0016](adr/0016-contrato-de-explicacoes-e-uso-de-ia.md) | persistência (tabelas V5), estado (status), segurança (ameaças) |
| Persistência PostgreSQL/volume, DDL/Flyway, JPA × JdbcClient, publicação atômica/rollback, versões, consultas SQL e API HTTP de consulta (rotas, filtros, limites, erros, snippet seguro) | [arquitetura/persistencia.md](arquitetura/persistencia.md) | ADR-0005 (decisão), correlação (modelo), estado (status) |
| Contas Google, sessão no servidor, CSRF, perfis de login, ownership, API de projetos, fila/worker, estágios/progresso, cancelamento/heartbeat/recuperação, quotas/kill switch/retenção e API de status | [arquitetura/plataforma.md](arquitetura/plataforma.md) | ADR-0008 (decisão), ADR-0013 (códigos), persistência (schema/API), ingestão (fontes), estado (status) |
| Arquitetura da informação, rotas/URL, telas, projeções visuais, estados, interação e apresentação da SPA | [arquitetura/visualizacao.md](arquitetura/visualizacao.md) | ADR-0010 (decisão), plataforma (APIs/ownership), persistência (consultas), estado (status) |
| Ingestão de fontes não confiáveis: upload/staging ZIP, GitHub público/SSRF, tarball streaming, extração segura, limites, diagnósticos e ciclo do snapshot | [arquitetura/ingestao.md](arquitetura/ingestao.md) | ADR-0009/0008/0013 (decisão/limites/códigos), persistência (schema/volume), plataforma (worker aciona ingestão), estado (status) |
| Estratégia de testes, corpus-ouro, fixtures, camadas de verificação e gate local | [qualidade/testes.md](qualidade/testes.md) | roadmap (só critérios de saída) |
| Threat model, segredos, código não confiável, guardrails de segurança e checklist | [qualidade/seguranca.md](qualidade/seguranca.md) | agentes (só aponta) |
| Linha de base de operação: log estruturado, request id, health | [qualidade/observabilidade.md](qualidade/observabilidade.md) | visao-geral (só aponta) |
| Acessibilidade da SPA: alvo WCAG 2.1 AA orientado, teclado/foco, diálogos, contraste, movimento reduzido, alternativa textual e evidências | [qualidade/acessibilidade.md](qualidade/acessibilidade.md) | ADR-0010 (decisão), visualizacao (rotas/estados), testes (verificação) |
| Por que uma decisão estrutural foi tomada, consequências e alternativas descartadas | [adr/](adr/) | docs de domínio, roadmap, índice (só link e linha do que foi decidido) |
| Instruções operacionais para agentes (ponto de entrada) | [AGENTS.md](../AGENTS.md) | aponta para processo/agentes; não duplica regra |
| Snapshots datados de estudos, spikes e retrospectivas (não são donos de regra) | `docs/analises/` (quando existirem) | nenhum contrato, estado ou regra mora aqui |

Os documentos de domínio citados nas decisões (analisadores, correlação, persistência, plataforma, ingestão, visualização, regras de desempenho, IA, operação) **nascem com a fase indicada no [roadmap.md](roadmap.md)**; `plataforma` (F3a/F3d/F3e-1/F3e-2), `ingestao` (F3b–F3c), `visualizacao` e `acessibilidade` (F4), `regras-desempenho` (F6) e `ia` (F7a) já nasceram; `operacao` nasce em F9. Enquanto não existem, o contrato em vigor é o resumido no ADR correspondente; não criamos documentos vazios nem especulativos.

## Regras da documentação

- Todo documento em `docs/` tem frontmatter `status` (`ativo`, `proposta` ou `obsoleto`), `dono`, `atualizado` e `revisar_quando`. Documento `obsoleto` é marcado e retirado dos links; não fica como segunda verdade.
- **Status de implementação não mora em prosa de domínio:** mora só em [estado.md](estado.md). O doc dono descreve o contrato e a maturidade (`proposta` até o primeiro teste/implementação validar).
- **Um dono por fato.** Ao precisar de algo que já existe em outro doc, referencie com link; não copie a tabela, a lista ou o número. Se um fato mudou, atualize o dono no mesmo PR.
- **Tamanho:** documento de domínio/qualidade deve caber em leitura dirigida — referência prática de até ~250–300 linhas. Passou disso, divide por subdomínio em vez de empilhar seções.
- **Contrato executável vence prosa:** schema JSON, enum, registro de regras e catálogo de erros são versionados em código/`contracts/`; o doc explica a semântica e aponta para eles. Testes garantem que doc e contrato não divergem.
- **Decisão estrutural → ADR novo**, curto (contexto, decisão, consequências, alternativas descartadas), com status e `revisar_quando`. ADR aceito não é reescrito: um novo o substitui e o antigo ganha `Substituído por ADR-XXXX`.
- **Análise não é dona de regra.** Arquivos datados em `docs/analises/` registram o porquê de uma decisão/estudo; se contradisserem um doc dono, o dono vence e a análise é marcada como superada.
- **Sem log de sessão de IA.** Histórico de mudanças vive em git/PR; o porquê estrutural em ADRs; o estado em `estado.md`.
- **Mudança de processo** segue o mesmo fluxo (PR, justificativa, ajuste no doc dono); checagens automáticas nascem junto do primeiro artefato que verificam, não antes.

## Ordem de leitura

1. [AGENTS.md](../AGENTS.md) — regras duras e mapa de leitura por tipo de tarefa.
2. Este mapa — descubra o dono do fato que você vai tocar.
3. Doc dono + ADRs relacionados (a lista de "Ler antes" da fase está no roadmap).
4. [estado.md](estado.md) — o que existe hoje, limitações e decisões em aberto.
