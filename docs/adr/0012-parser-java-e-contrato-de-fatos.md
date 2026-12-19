# ADR-0012 — Parser Java e contrato de fatos v0

- **Status:** Aceita com ressalva
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0002](0002-stack-e-empacotamento.md) · [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [análise do spike](../analises/2026-12-19-spike-extracao.md) · [`facts v0`](../../contracts/schemas/facts/v0/facts.schema.json)
- **Revisar quando:** F2 medir a cobertura após as heurísticas determinísticas; se a resolução de chamadas/assinaturas continuar insuficiente para fluxos e regras; ou se TypeScript/Java mudarem o formato de fatos.

## Contexto

O spike F1 comparou JavaParser 3.29.0 + SymbolSolver (source-only, sem jars do projeto) com Eclipse JDT 3.47.0 no backend Java/Spring da Editalux (380 arquivos, 28,3 mil linhas, 20 controllers) e validou o TypeScript Compiler API 5.7.3 no frontend (122 arquivos, 16,8 mil linhas). Critérios acordados: endpoints ≥ 95% com lacunas justificadas; três fluxos (chat, busca, criação de Radar) completos ou com `unresolved` explícito; referência de ~85% de chamadas internas resolvidas para JavaParser — JDT só entraria com ganho material (≥ 15 p.p.) e setup aceitável.

Resultados agregados: endpoints **77/77 (100%)**; 27/27 entidades↔tabelas por nome; JavaParser resolveu **66,4%** de todas as chamadas e **67,5%** das chamadas com receptor do projeto (implícitas: 78,4%); JDT resolveu 70,5% do total (+4,1 p.p.) e 65,3% com receptor do projeto (−2,2 p.p.), com 5.341 problemas de compilação por falta de libs externas e exigência de versão compatível com Java 21. Nos métodos dos três fluxos, 229/262 chamadas resolveram (**87,4%**) e as 33 não resolvidas são explicáveis por categorias conhecidas (Lombok, Spring Data herdado, assinaturas com tipos externos, logging). O frontend produziu 96 componentes, 224 relações `renders` distintas e 72 chamadas HTTP; **72/72** casaram com endpoints após normalizar método+path.

## Decisão

- **Java:** adotar **JavaParser + SymbolSolver**, modo **source-only** (sem executar Maven/build, sem baixar jars do projeto), no worker Java de F2. O JDT é descartado para o MVP por ganho não material, pior taxa em receptores do projeto e maior custo de setup/problemas.
- **Ressalva registrada:** a resolução semântica bruta do codebase fica **abaixo da referência de ~85%** (67,5% das chamadas com receptor do projeto; 66,4% do total). F2 deve:
  1. implementar registros determinísticos para as categorias conhecidas de `unresolved` — acessores Lombok, CRUD herdado de `JpaRepository`/Spring Data, chamadas a métodos de projeto cuja assinatura cita tipo externo não resolvido, logger/SLF4J — sempre com evidência e diagnóstico se não resolvido;
  2. medir cobertura separada (total, receptor do projeto, implícitas, categorias de `unresolved`) e expor isso em `Coverage`/`Diagnostic`, nunca esconder;
  3. se, após as heurísticas, a cobertura continuar imprópria para fluxos/regras, **abrir ADR novo** para avaliar resolução opcional de classpath via Maven Resolver (sem rodar plugins/build do projeto) ou outra alternativa.
- **Frontend:** adotar **TypeScript Compiler API 5.7** com o `tsconfig` real do projeto, no worker Node/TS de F5; extrair `ui_component`, funções, `renders` e `HttpCallFact`. O detector inicial cobre cliente `api`/`axios`/`fetch`; wrappers/URLs dinâmicas devem virar `HttpCallFact` com `urlKind: dynamic`/`unresolved`/diagnóstico, não sumir.
- **Contrato de fatos v0:** criar `contracts/schemas/facts/v0/facts.schema.json` como contrato provisório de saída dos workers: `factsVersion`, `workerId`, `workerVersion`, `language`, `nodes`, `edges`, `httpCalls`, `diagnostics`; evidência embutida por span (`path`, linhas/colunas, `sourceType`); `httpCalls` é fato separado (a correlação cria a aresta `http_calls` para o endpoint; workers não emitem `http_calls` em `edges`); `inferred` exige `heuristicId`/`heuristicVersion`/`confidence`. Fatos são determinísticos (sem tempo/aleatório) e viram modelo canônico na correlação.
- **Endpoints:** extração por anotações de mapping com path literal/array simples; expressões dinâmicas/constantes não resolvidas viram diagnóstico (`unresolved`), nunca endpoint inventado.
- **Código do spike descartado:** nada do harness vai para produção; F2 reimplementa com testes/fixtures e o contrato `facts v0` (ajustes incompatíveis geram `factsVersion` nova + doc/ADR).

## Consequências

- F2 começa com uma base leve, determinística e sem execução de código, sabendo explicitamente que o grafo de chamadas do codebase será parcial e que as heurísticas de Lombok/Spring Data/tipos externos são escopo obrigatório para cobertura útil.
- O `Coverage` passa a ter métricas por categoria de resolução e `unresolved`, usadas nas regras e na UI para não superestimar certeza.
- A opção de classpath resolution fica condicionada a evidência de F2, sem introduzir rede/execução de build agora.
- O contrato de fatos separa responsabilidades: worker extrai fatos brutos normalizados; correlação faz o vínculo cross-stack (inclusive `http_calls`) e calcula camadas/confiança.
- O frontend pode ser analisado de forma independente; o vínculo com endpoints usa normalização de path variável e deve manter candidatos/ambiguidade.

## Alternativas descartadas

- **Eclipse JDT no MVP:** bindings um pouco melhores de bibliotecas, mas sem ganho material (≥15 p.p.), pior em receptores do projeto, 5.341 problemas por falta de libs e restrição de versão (3.48 exigiu Java 25); setup/classpath não se pagam agora.
- **Executar Maven/build para obter classpath agora:** contraria source-only e o threat model (ADR-0009); fica como opção futura via ADR, se necessária.
- **Tree-sitter/regex para Java ou TS:** endpoints poderiam sair, mas chamadas/DI/JPA/`renders`/HTTP perderiam resolução e evidência; adequado só como fallback futuro.
- **Extrair chamadas/relações com LLM:** não determinístico, caro e sem evidência auditável (ADR-0007).
- **Contrato de fatos só em prosa:** sem schema executável, F2/F5 divergiriam; o JSON Schema v0 é validado no gate junto com `model` v0.
- **`http_calls` emitido pelo worker TS:** o worker não conhece endpoints do backend; manter `httpCalls` separado até a correlação evita acoplar linguagens.
