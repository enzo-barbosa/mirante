---
status: ativo
dono: arquitetura
atualizado: 2026-12-19
revisar_quando: mudar a transformação de fatos em modelo, layers, evidência, dispatch de interface, cobertura agregada ou algoritmo/orçamento de fluxos
---

# Arquitetura — Correlação e fluxos

Dono do contrato de **correlação `facts v0 → modelo v0`** e do **flow builder backend**. A semântica do modelo e dos fluxos mora em [modelo-arquitetural.md](modelo-arquitetural.md) e no schema [`model v0`](../../contracts/schemas/model/v0/model.schema.json); a extração nos workers em [analisadores.md](analisadores.md); o armazenamento em [persistencia.md](persistencia.md). Onde schema e doc divergirem, o schema vence. Status em [estado.md](../estado.md).

## 1. Fronteira

A correlação roda no backend **fora do banco**, consome um artefato `facts v0` (Java; TS entra na F5) e produz um `ModelArtifact` determinístico validado contra `model v0`. Não executa worker, não lê snapshot, não acessa rede e não decide persistência/API. Em F2c os fluxos são `scope = backend`; `e2e`, `http_calls` e `renders` são F5. Achados (`findings`) ficam **vazios** até F6 (o schema já prevê a lista).

- **Validação de fatos:** `FactsValidator` verifica versão `v0`, worker/versão, linguagem `java`, `httpCalls` vazio, kinds/derivações/confianças/evidence spans e paths relativos (sem `/` inicial, `\`, `.` ou `..`), unicidade de chaves de nó/relação, unicidade semântica `(from,to,kind,discriminator)`, referências de `parentKey`/`fromKey`/`toKey`, `inferred` com `confidence/heuristicId/heuristicVersion`, diagnósticos (`code` `^[A-Z][A-Z0-9_]+$`, severidade, mensagem) e `coverage.metrics` não negativas. Violação → `FactsValidationException` com código **`FACTS_INVALID`**; o run vira `failed` (ver persistência).
- **Referências no flow builder:** aresta de fluxo para nó inexistente → `CorrelationException("CORRELATION_INVALID_REFERENCE")`.

## 2. Evidência

- Fatos têm evidência embutida por nó/relação; a correlação cria `Evidence` do modelo com produtor **adapter** (`producerId = workerId`, `producerVersion = workerVersion`) e `sourceType` preservado.
- **ID determinístico:** `ev-<sha256(producerType \n producerId \n producerVersion \n path \n startLine \n startCol \n endLine \n endCol \n sourceType)[0:24]>`; a mesma localização+produtor é deduplicada; `note` é preservada quando presente. Lista final ordenada por `id`.
- Todo nó e relação referencia `evidenceIds` únicos, ordenados e não vazios, todos presentes em `evidence[]`. A relação `interface-dispatch` reutiliza evidências adapter do `implements`/`extends` e do método de implementação; não cria localização sintética. `producerType = correlator` fica reservado para evidência de correlação futura com local próprio.

## 3. Nós, relações e camadas

- Chaves, `kind`, `name`, `qualifiedName`, `language`, `moduleKey`, `parentKey`, `derivation` e `confidence` dos fatos são preservados; `metadata` e `attributes` viram cópias ordenadas (`TreeMap`); `discriminator`, `heuristicId`/`heuristicVersion` e evidências das relações são preservados.
- **`layer` derivada (não altera `kind`):**

| Origem | `layer` |
|---|---|
| `module` | `backend.module` |
| `endpoint` | `backend.endpoint` |
| `table` | `backend.table` |
| `external_service` | `external` |
| `unresolved` | `unresolved` |
| `type` / `function` (pelo `stereotype` do tipo; função usa o `ownerKey`) | `backend.controller`, `backend.service`, `backend.repository`, `backend.entity`, `backend.configuration`, `backend.client`, `backend.job`, `backend.listener` ou `backend.other` |

- Nós ordenados por `key`; relações por `key`; evidências por `id`; diagnósticos por `(code, path, startLine, message, producerId)`. O mesmo artefato de fatos com a mesma versão de correlação produz os mesmos bytes.
- **Diagnósticos:** diagnósticos dos fatos são convertidos com `producerId = workerId`, `producerVersion = workerVersion`, `details` preservado; diagnósticos do flow builder usam `producerId = flow-builder`, `producerVersion = 1`.

## 4. Dispatch por interface (`interface-dispatch` v1)

Para reduzir o grafo de chamadas em interfaces do projeto sem classpath/Spring:

- Considera classes/records/enums do projeto que implementam interfaces do projeto (diretamente, via superclasse do projeto ou por interface que estende interface) e funções de interface (`parentKey` = tipo interface).
- Procura função de implementação com mesmo **nome + assinatura normalizada sem espaços** (`metadata.signature`) na própria classe e, em seguida, na cadeia de superclasses do projeto (BFS determinístico); o primeiro encontrado é o alvo.
- Cria relação `calls` `function (interface) → function (implementação)` com `derivation = inferred`, `confidence = medium`, `heuristicId = interface-dispatch`, `heuristicVersion = 1`, `discriminator = interface-dispatch`, `attributes = {"dispatch":"interface"}`, evidências = união das evidências do caminho `implements`/`extends` + evidência da função de implementação.
- Chave determinística: `edge:calls:dispatch:<sha256(fromKey + "\n" + toKey)[0:24]>`. Várias implementações geram uma relação por implementação (todas visíveis); não há escolha silenciosa. Se a relação semântica já existe nos fatos, não duplica. Métrica `correlation.interface_dispatch_edges`.

## 5. Cobertura agregada (`model.coverage.metrics`)

Objeto de inteiros ordenado, sem percentuais; persiste em `coverage` e alimenta a UI/regras:

- `worker.<language>.<métrica>`: cópia de toda métrica de `facts.coverage.metrics` (ex.: `worker.java.call_sites`, `worker.java.calls_project_receiver_inferred`).
- `model.nodes`, `model.nodes.<kind>`, `model.unresolved_nodes`, `model.edges`, `model.edges.<kind>`, `model.evidence`, `model.diagnostics`, `model.flows`, `model.flow_steps`, `model.flows.truncated`, `model.findings` (0 em F2c) e `correlation.interface_dispatch_edges`.
- Chaves por kind só aparecem quando há ao menos um nó/relação daquele kind; as demais são sempre emitidas.

## 6. Flow builder backend (`builderVersion = 1`)

- **Entradas e escopo:** um fluxo por nó `endpoint` (ordenados por `key`), `scope = backend`, `key = flow:backend:<sha256(entryNodeKey)[0:24]>`.
- **Passos:** passo raiz é o endpoint (`stepKey = s0`, `parentStepKey/viaEdgeKey/cycleTargetStepKey = null`, `depth = 0`, `branchIndex = 0`, `isPrimary = true`). A partir do endpoint segue `handled_by`; de função segue `calls`, `calls_external`, `reads`, `writes`; `depends_on`/`extends`/`implements`/`maps_to` não entram em fluxo. Passos recebem `stepKey = s<índice>` na ordem de inserção (DFS pré-ordem determinística), `parentStepKey` do passo pai e `viaEdgeKey` da aresta percorrida.
- **Ordem e ramos:** arestas de saída ordenadas por prioridade de kind (`handled_by` 0, `calls` 1, `calls_external` 2, `reads` 3, `writes` 4), depois `toKey`, `discriminator`, `key`. `branchIndex` é o índice 0.. entre as arestas elegíveis do pai; o filho de índice 0 é o caminho principal (`isPrimary = parent.isPrimary && branchIndex == 0`), os demais são ramos visíveis.
- **Ciclos:** se o alvo já é ancestral no caminho atual, cria-se um passo com `cycleTargetStepKey` apontando o passo ancestral e **não se recursa**; o passo de ciclo tem `nodeKey` do alvo, `viaEdgeKey` da aresta e mesmo pai/depth como qualquer filho.
- **Orçamento:** `MAX_DEPTH = 24` e `MAX_STEPS = 256` por fluxo (`FlowBuilder`). Ao tentar exceder, para de expandir, marca `Flow.truncated = true` e emite diagnóstico `FLOW_TRUNCATED` (`warning`, produtor `flow-builder`, versão `1`, `details = {flowKey, entryNodeKey, maxDepth, maxSteps}`).
- Fluxos são **cache derivado** recomputável; o banco guarda `flow`/`flow_step` ligados ao run, nunca são fonte de verdade do grafo.

## 7. Testes críticos

- `ModelCorrelationTest`: fatos e modelo validados contra `facts v0`/`model v0`, determinismo byte-a-byte, layers, evidências/IDs/produtores, `interface-dispatch`, cobertura agregada, fluxo principal/ramos/leaves, mapeamento de diagnóstico e golden `fixtures/golden/backend-model.json`.
- `FactsValidatorTest`: casos negativos de versão, linguagem, `httpCalls`, cobertura, nós/evidências/paths, relações/refs/inferred, diagnósticos e duplicidades → `FACTS_INVALID`.
- `FlowBuilderTest`: ordem/branchIndex/primary, ciclos, corte por profundidade e passos, endpoint sem handler, ausência de endpoints e referência inexistente.
- `PersistenceIntegrationTest`: pipeline completo e fluxo persistido/consultável em SQL (detalhe em [persistencia.md](persistencia.md)).
