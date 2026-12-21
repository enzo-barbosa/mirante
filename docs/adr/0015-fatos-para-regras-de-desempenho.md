# ADR-0015 — Fatos para regras de desempenho (`ruleFacts`)

- **Status:** Aceita
- **Data:** 2026-12-21
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0006](0006-regras-desempenho-e-achados.md) · [ADR-0012](0012-parser-java-e-contrato-de-fatos.md) · [`facts v0`](../../contracts/schemas/facts/v0/facts.schema.json) · [analisadores.md](../arquitetura/analisadores.md) §4.6
- **Revisar quando:** uma regra precisar de sinal estrutural que não caiba em `ruleFacts`; o worker Java ou o formato de fatos mudar de forma incompatível; ou a extração de laços/def-use/associações passar a usar resolução mais forte.

## Contexto

O ADR-0006 decidiu que as regras `PERF-001`…`PERF-005` rodam no backend, de forma determinística, lendo o modelo em memória + fatos + fatos de configuração. O contrato `facts v0` da F2 já traz anotações por nome, chamadas/arestas agregadas, `reads`/`writes`, `calls_external`, `@Async` e mapeamento entidade→tabela, mas **não** carrega os sinais necessários para as cinco regras: laços/streams, contexto e ordem de cada call site, dependências locais entre chamadas, associações JPA (`LAZY`/`EAGER`, default, `join fetch`/`@EntityGraph`), paginação/limite de consultas, `@Transactional`/`readOnly` e `spring.jpa.open-in-view`.

Esses sinais são extraídos do AST pelo worker Java (source-only), não pelo motor de regras: o engine não lê o snapshot nem o código-fonte analisado, preservando a fronteira worker → fatos → correlação → regras e a auditabilidade por evidência.

## Decisão

- Adicionar ao `facts v0` um bloco **opcional e aditivo** `ruleFacts`, emitido pelo worker Java (ausente nos fatos TS e aceito por fatos legados):
  - `functions[]`: `functionKey`, `returnType` normalizado/limitado, `returnsCollection`, `transactional`, `readOnly`, `async`;
  - `loops[]`: `id` determinístico, `functionKey`, `kind` (`for`/`foreach`/`while`/`do`/`stream`/`foreach_call`), `iteratesCollection`, evidência;
  - `callSites[]`: `callerKey`, `targetKey`, `edgeKind` (`calls`/`calls_external`), derivação/confiança/heurística, `order`, `standalone`, `blockId`, `statementIndex`, `assignedSymbols[]`, `usedSymbols[]` (somente identificadores, nunca literais/valores), `loopIds[]`, evidência;
  - `associations[]`: `ownerTypeKey`, `ownerType`, `fieldName`, `targetType`, `relation` (`OneToMany`/`ManyToMany`/`ManyToOne`/`OneToOne`), `fetch` (`LAZY`/`EAGER`), `fetchExplicit`, evidência;
  - `associationAccesses[]`: `functionKey`, `ownerTypeKey`, `associationName`, `fetch`, `loopIds[]`, evidência;
  - `repositoryQueries[]`: `functionKey`, `paginationKinds[]` (`pageable`/`sort`/`page`/`slice`/`limit`/`first`/`top`), `joinFetch`, `entityGraph`, evidência — sem armazenar o texto da query;
  - `config[]`: apenas a chave booleana `spring.jpa.open-in-view` com evidência `config`; demais chaves/valores continuam fora do artefato.
- `factsVersion` continua `"v0"` (evolução aditiva compatível; sem mudança em `model v0` nem migração). O worker Java emite o bloco sempre (arrays vazios quando não há sinais); o worker TS não o emite.
- O backend valida o bloco (`FactsValidator`: referências, evidências, enums, booleanos, listas e duplicidades) e registra as evidências de `ruleFacts` como evidência adapter do worker no modelo, para que os achados da F6 possam referenciá-las sem criar localização sintética.
- O motor de regras (F6b) continua responsável por decidir quais sinais viram achado/diagnóstico e por aplicar confiança/anti-falso-positivo; `ruleFacts` são **fatos de entrada**, não achados.
- Segurança: `ruleFacts` nunca inclui literais de argumentos, texto de query ou valores de configuração fora da allowlist booleana; `usedSymbols`/`assignedSymbols` são apenas identificadores normalizados e limitados.

## Consequências

- As regras passam a ser avaliadas sem tocar no snapshot e sem duplicar parsing Java no backend.
- O artefato de fatos cresce com sinais estruturais compactos e determinísticos; o modelo canônico continua sem esses detalhes (não polui `metadata` de nós nem a UI).
- Fixtures/goldens do worker Java e testes de contrato precisam cobrir o novo bloco; fatos antigos/sem `ruleFacts` continuam válidos.
- A resolução de laços/associações/def-use continua sintática/source-only e conservadora; limitações explícitas (ex.: lambdas sem tipo fora de coleção direta/stream, associações apenas em campos, query dinâmica) ficam documentadas em `analisadores.md` e cobertas por casos negativos.

## Alternativas descartadas

- **Guardar os sinais em `metadata` dos nós:** poluiria o modelo/UI (o painel exibe metadata) e misturaria fatos de regra com identidade do nó; `ruleFacts` separa o contrato de entrada das regras.
- **Motor de regras ler o snapshot e reparsear Java:** quebraria a fronteira worker/fatos e duplicaria resolução/limites de segurança.
- **Criar um artefato de fatos separado por regra:** mais um artefato/versão e mais complexidade de publicação sem ganho; o bloco opcional em `facts v0` é aditivo e versionado pelo `workerVersion`.
- **Emitir achados já no worker:** decisão do ADR-0006 mantém o motor determinístico no backend, com catálogo/confiança centralizados e paridade doc↔registro.
