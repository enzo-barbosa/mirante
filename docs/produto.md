---
status: ativo
dono: produto
atualizado: 2026-12-25
revisar_quando: mudar o público-alvo, o perímetro do MVP ou as métricas de sucesso
---

# Produto — Mirante

## Problema

Compreender um sistema de médio ou grande porte exige cruzar arquivos, classes, controllers, services, repositories, chamadas HTTP e tabelas, além de ferramentas que cobrem só pedaços (IDE, OpenAPI, APM, documentação desatualizada). O custo não é achar uma classe: é **enxergar a operação inteira** e saber onde um padrão de risco realmente aparece.

## Público e contexto

Projeto pessoal de **portfólio profissional**, não comercial: o autor é o operador e o primeiro usuário; leitores do portfólio (recrutadores, pessoas desenvolvedoras) são usuários secundários. Não há planos, cobrança, times ou organizações. A validação inicial usa a **Editalux** (sistema Java 21/Spring Boot + React/TypeScript + PostgreSQL) como corpus de referência e cobaia.

## Proposta

Uma plataforma web em que a pessoa:

1. entra com Google e envia um ZIP ou o link de um repositório público do GitHub;
2. acompanha uma análise estática **determinística** de Spring Boot (Java/Maven), React (TypeScript/Vite) e migrations SQL/Flyway;
3. navega por um mapa arquitetural em níveis — módulos, tipos, endpoints, tabelas e serviços externos — com evidência em `arquivo:linha`;
4. seleciona uma operação e percorre seu fluxo ponta a ponta (origem no frontend → endpoint → controller → service → repository → tabela/serviço externo), vendo ramificações, fronteiras assíncronas e lacunas explícitas;
5. revisa achados de desempenho conservadores, cada um com categoria, confiança, premissas, receita de verificação, recomendação e o que o refutaria;
6. quando a camada de IA está habilitada, pede explicações e faz perguntas recebendo respostas ancoradas em evidências validadas do modelo.

## Princípios de produto

- **Determinismo primeiro, IA depois.** Parsing, extração, correlação, fluxos e regras são código convencional; o LLM nunca é fonte de fato nem constrói o grafo. A IA só interpreta e explica o que o núcleo já provou, e é desligável.
- **Evidência e confiança explícitas.** Toda afirmação aponta para local verificável e diz como foi obtida (constatada, resolvida, inferida) e com que confiança. O que não foi resolvido aparece como `unresolved`, nunca some.
- **Complexidade proporcional.** Monólito modular, PostgreSQL, fila no banco, sem broker, banco de grafo, banco vetorial ou multi-agente. IA e observabilidade de execução entram por último, com gatilho.
- **Privacidade e isolamento.** O snapshot e os resultados pertencem ao usuário que os enviou; código analisado é dado não confiável, nunca executado; segredos não entram em log, evidência ou contexto de IA.
- **Anti-falso-positivo.** Achado sem evidência completa não é emitido; impacto real não é afirmado sem runtime; recomendações são específicas ao código e trazem riscos.

## Perímetro do MVP

**Alvo de análise:** um repositório contendo **um app Spring Boot (Maven, Java 21)**, **um app React/Vite/TypeScript** e **migrations Flyway/PostgreSQL**. A análise é *source-only*: lê o código e a configuração, sem executar build, instalar dependências ou rodar o projeto.

**Dentro do MVP:**

- Contas com login Google (sessão no servidor + CSRF), dashboard, projetos, propriedade por usuário e limites globais.
- Ingestão por ZIP e repositório público do GitHub, com fila única, progresso, cancelamento, recuperação após crash e limites de recurso.
- Análise Java/Spring: módulos, tipos, funções, camadas/estereótipos, endpoints, injeção, chamadas, repositórios, entidades e relacionamentos, tabelas/colunas de migrations, configuração por allowlist, chamadas externas, fronteiras assíncronas e `unresolved`.
- Análise React/TS: componentes (`ui_component`), funções/hooks, relação `renders`, chamadas HTTP (método/URL/base URL) e rotas como metadado quando detectáveis.
- Correlação e modelo arquitetural v0: vínculo frontend↔backend com confiança/candidatos, entidade↔tabela, fluxos DAG em cache, cobertura e diagnósticos.
- Visualização em quatro visões (visão geral, mapa do módulo, exploração, fluxo da operação), busca, painel de detalhe, gaveta de código, lista/detalhe de achados e URL navegável.
- Regras de desempenho `PERF-001` a `PERF-005` e seus achados.
- Camada de IA (MVP-2, última fase do MVP): explicações e perguntas com citações validadas, quotas, orçamento, consentimento e kill switch.
- Publicação na VPS compartilhada com a Editalux em projeto isolado (F9).

**Fora do MVP:** diff arquitetural entre versões; overlay de runtime/OpenTelemetry; categoria `hipotese`; busca vetorial/híbrida; regras de índice, cache, async, timeout, duplicidade e over-fetch; outras stacks/linguagens (Gradle, backend Node, Next.js etc.); GitHub privado/OAuth; e-mail/senha, verificação e reset por e-mail; times/papéis/admin/billing; compartilhamento público, exportação, relatórios e visões salvas; reanálise agendada; CLI/desktop; correção automática de código; agentes autônomos; filas/eventos além do atributo `async`.

**Ordem de execução, fases e itens pós-MVP:** [roadmap.md](roadmap.md).

## Métricas de sucesso do MVP (metas iniciais, calibráveis)

Medidas no corpus Editalux (ver estratégia de verificação em [qualidade/testes.md](qualidade/testes.md)):

- ≥ 95% dos endpoints auditados extraídos; 100% das lacunas justificadas como diagnóstico ou `unresolved`.
- ≥ 90% das entidades mapeadas para sua tabela.
- 100% dos call sites HTTP do frontend classificados como vinculados, ambíguos ou explicitamente não vinculados.
- Fluxos de três operações reais completos ou com salto `unresolved` visível.
- Nenhum achado sem evidência completa; todos os achados emitidos no corpus revisados manualmente.
- Na camada de IA: 100% das afirmações do conjunto-ouro com citação válida e nenhuma entidade inexistente.
- Testes de isolamento entre usuários e de ausência de execução de código do projeto analisado verdes.
- Orçamentos iniciais de desempenho: análise da Editalux ≤ 2 min; consulta de vizinhança ≤ 300 ms p95; fluxo renderizado ≤ 1 s. Calibrar no spike (F1) e no deploy (F8).

## Não-objetivos

- Ser SaaS comercial, multi-tenant ou concorrente de APM/observabilidade.
- Substituir IDE, code review ou testes; não gera nem edita o código do usuário.
- Executar o projeto analisado ou instalar suas dependências.
- Explicar qualquer linguagem/framework fora do perímetro do MVP.
