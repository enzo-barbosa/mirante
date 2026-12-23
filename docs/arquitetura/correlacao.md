---
status: ativo
dono: arquitetura
atualizado: 2026-12-23
revisar_quando: mudar a transformação de fatos em modelo, validação multi-fatos, suporte a múltiplos módulos/workspaces, ruleFacts/evidências, layers, evidência, dispatch de interface, vínculo HTTP, cobertura agregada ou algoritmo/orçamento de fluxos
---

# Arquitetura — Correlação e fluxos

Dono do contrato de **correlação `facts v0 → modelo v0`** (multi-fatos Java+TS), do **vínculo `httpCalls → endpoint`** e do **flow builder backend/e2e**. A semântica do modelo e dos fluxos mora em [modelo-arquitetural.md](modelo-arquitetural.md) e no schema [`model v0`](../../contracts/schemas/model/v0/model.schema.json); a extração nos workers em [analisadores.md](analisadores.md); o armazenamento em [persistencia.md](persistencia.md). Onde schema e doc divergirem, o schema vence. Status em [estado.md](../estado.md).

## 1. Fronteira

A correlação roda no backend **fora do banco**, consome um ou mais artefatos `facts v0` (Java e, quando o snapshot tem frontend, TypeScript) e produz um `ModelArtifact` determinístico validado contra `model v0`. Não executa worker, não lê snapshot, não acessa rede e não decide persistência/API. `correlationVersion = "2"` e `flowBuilderVersion = "2"` ficam registrados em `analysis_run.versions`; `model v0` e `facts v0` não mudam. A correlação devolve `findings` vazio; o motor de regras pós-correlação (`applying_rules`, [regras-desempenho.md](regras-desempenho.md)) acrescenta os achados ao mesmo `ModelArtifact` antes da publicação.

- **Saída antes das regras:** nós/relações/fluxos/evidências/diagnósticos/cobertura da correlação; `model.findings = 0` e `rules.*` ausentes até o `RuleEngine` (F6b).
- **Validação de fatos:** `FactsValidator` verifica versão `v0`, worker/versão, `language` ∈ `java`/`typescript`, kinds/derivações/confianças/evidence spans e paths relativos (sem `/` inicial, `\`, `.` ou `..`), unicidade de chaves de nó/relação, unicidade semântica `(from,to,kind,discriminator)`, referências de `parentKey`/`fromKey`/`toKey`, `inferred` com `confidence/heuristicId/heuristicVersion`, diagnósticos (`code` `^[A-Z][A-Z0-9_]+$`, severidade, mensagem), `coverage.metrics` não negativas e, quando presente, o bloco aditivo `ruleFacts` (listas presentes, referências de nó/função, enums/booleanos/limites, `loopIds` existentes, duplicidades, `inferred` com heurística, `config` só `spring.jpa.open-in-view` com evidência `config`).
  - **Java:** `httpCalls` deve ser vazio.
  - **TypeScript:** `httpCalls[]` é validado (`callerKey` precisa existir em `nodes`, `httpMethod` ∈ `GET/POST/PUT/DELETE/PATCH/REQUEST`, `url` não vazio, `urlKind` ∈ `literal/template/dynamic`, evidências válidas); fatos vazios com diagnósticos (`TSCONFIG_*`, por exemplo) são aceitos.
  - **Entre artefatos:** produtores (`workerId`) duplicados, chaves de nó/relação duplicadas ou relações semânticas duplicadas entre artefatos → `FACTS_INVALID`. Violação → `FactsValidationException` com código **`FACTS_INVALID`**; o run vira `failed` (ver persistência).
- **Referências no flow builder:** aresta de fluxo para nó inexistente → `CorrelationException("CORRELATION_INVALID_REFERENCE")`.

## 2. Evidência

- Fatos têm evidência embutida por nó/relação/chamada HTTP; a correlação cria `Evidence` do modelo com produtor **adapter** (`producerId = workerId`, `producerVersion = workerVersion`) e `sourceType` preservado. Evidências de `ruleFacts` (laços, call sites, associações, acessos, queries, config) também são registradas como adapter no mesmo registro determinístico, sem criar nó/relação, para que achados de F6b as referenciem.
- **ID determinístico:** `ev-<sha256(producerType \n producerId \n producerVersion \n path \n startLine \n startCol \n endLine \n endCol \n sourceType)[0:24]>`; a mesma localização+produtor é deduplicada; `note` é preservada quando presente. Lista final ordenada por `id`.
- Todo nó e relação referencia `evidenceIds` únicos, ordenados e não vazios, todos presentes em `evidence[]`. A relação `interface-dispatch` reutiliza evidências adapter do `implements`/`extends` e do método de implementação; relações `http_calls` vinculadas usam a união das evidências do call site (TS) e do nó endpoint (Java). Relações não vinculadas usam a evidência do call site; o nó `unresolved` acumula as evidências de todos os call sites que compartilham sua identidade. Não cria localização sintética; `producerType = correlator` fica reservado para evidência de correlação futura com local próprio.

## 3. Nós, relações e camadas

- Chaves, `kind`, `name`, `qualifiedName`, `language`, `moduleKey`, `parentKey`, `derivation` e `confidence` dos fatos são preservados; `metadata` e `attributes` viram cópias ordenadas (`TreeMap`); `discriminator`, `heuristicId`/`heuristicVersion` e evidências das relações são preservados. Nós, relações e evidências dos dois artefatos são mesclados; `renders` do worker TS entram como relações `resolved` comuns. Múltiplos módulos Maven e múltiplos workspaces frontend são suportados sem mudança de contrato: cada nó mantém o `moduleKey` do seu módulo/workspace (`module:maven:...`, `module:frontend:...`) e todos os caminhos de evidência continuam relativos à raiz do snapshot. O vínculo HTTP considera todos os endpoints de todos os módulos e mantém ambiguidades explícitas.
- **`layer` derivada (não altera `kind`):**

| Origem | `layer` |
|---|---|
| `module` Java | `backend.module` |
| `module` TypeScript | `frontend.module` |
| `endpoint` | `backend.endpoint` |
| `table` | `backend.table` |
| `external_service` | `external` |
| `unresolved` | `unresolved` |
| `ui_component` | `frontend.ui` |
| `function` TypeScript com `metadata.kind = "hook"` | `frontend.hook` |
| demais `function` TypeScript | `frontend.other` |
| `type` / `function` Java (pelo `stereotype` do tipo; função usa o `ownerKey`) | `backend.controller`, `backend.service`, `backend.repository`, `backend.entity`, `backend.configuration`, `backend.client`, `backend.job`, `backend.listener` ou `backend.other` |

- Nós ordenados por `key`; relações por `key`; evidências por `id`; diagnósticos por `(code, path, startLine, message, producerId)`. O mesmo conjunto de fatos com a mesma versão de correlação produz os mesmos bytes (a ordem de entrada dos artefatos não altera a saída).
- **Diagnósticos:** diagnósticos dos fatos são convertidos com `producerId = workerId`, `producerVersion = workerVersion`, `details` preservado; diagnósticos do flow builder usam `producerId = flow-builder`, `producerVersion = "2"`; diagnósticos de vínculo HTTP usam `producerId = correlator`, `producerVersion = "2"`.

## 4. Dispatch por interface (`interface-dispatch` v1)

Para reduzir o grafo de chamadas em interfaces do projeto sem classpath/Spring:

- Considera classes/records/enums do projeto que implementam interfaces do projeto (diretamente, via superclasse do projeto ou por interface que estende interface) e funções de interface (`parentKey` = tipo interface).
- Procura função de implementação com mesmo **nome + assinatura normalizada sem espaços** (`metadata.signature`) na própria classe e, em seguida, na cadeia de superclasses do projeto (BFS determinístico); o primeiro encontrado é o alvo.
- Cria relação `calls` `function (interface) → function (implementação)` com `derivation = inferred`, `confidence = medium`, `heuristicId = interface-dispatch`, `heuristicVersion = 1`, `discriminator = interface-dispatch`, `attributes = {"dispatch":"interface"}`, evidências = união das evidências do caminho `implements`/`extends` + evidência da função de implementação.
- Chave determinística: `edge:calls:dispatch:<sha256(fromKey + "\n" + toKey)[0:24]>`. Várias implementações geram uma relação por implementação (todas visíveis); não há escolha silenciosa. Se a relação semântica já existe nos fatos, não duplica. Métrica `correlation.interface_dispatch_edges`.

## 5. Vínculo HTTP (`http-call-binding` v1)

Consome os `httpCalls` dos fatos TypeScript e os nós `endpoint` (metadata `httpMethod` e `path`) e produz relações `http_calls`, nós `unresolved` e diagnósticos. O worker TS não emite aresta `http_calls`; ele apenas expõe os call sites.

- **Normalização de URL:** remove query/fragmento; URLs absolutas/esquema-relativas perdem origem e viram path; garante `/` inicial, colapsa barras repetidas e remove barra final exceto `/`; placeholders `{qualquer}` e `{}` viram `{}`. `url="<dynamic>"`/`urlKind = dynamic` nunca casa.
- **Método:** casa quando o método do endpoint é igual ao da chamada ou `ANY`; chamada com `httpMethod = REQUEST` casa por path com qualquer método de endpoint (mantendo candidatos explícitos).
- **Path:** segmentos são comparados na mesma quantidade; segmento dinâmico `{}` do endpoint casa com qualquer segmento não vazio da chamada; os demais segmentos precisam ser iguais.
- **Classificação por call site:**
  - 1 endpoint candidato com `urlKind = literal` → uma relação `http_calls` `inferred`, `confidence = high`, `heuristicId = http-call-binding`, `heuristicVersion = 1`, `matchKind = literal`;
  - 1 endpoint candidato com `urlKind = template` → `inferred`, `confidence = medium`, `matchKind = template`;
  - >1 endpoint candidato → uma relação `http_calls` `inferred` `low` por endpoint candidato, todas visíveis, com `matchKind = ambiguous`, mais diagnóstico `HTTP_CALL_AMBIGUOUS`;
  - 0 candidatos (URL estática sem endpoint correspondente) ou URL dinâmica → nó `unresolved` + relação `http_calls` `direct` + diagnóstico `HTTP_CALL_UNLINKED`.
- **Relações vinculadas/ambíguas:** `fromKey = callerKey` (ui_component/função de topo TS), `toKey = endpoint`; `attributes = {httpMethod, urlTemplate, urlKind, matchKind}` (URL normalizada no `urlTemplate`); `discriminator = "<httpMethod> <urlTemplate>"`; `key = edge:http_calls:<sha256(fromKey + "\n" + toKey + "\nhttp_calls\n" + discriminator)[0:24]>`; evidências = união ordenada call site + endpoint. O mesmo par semântico `(from,to,http_calls,discriminator)` acumula evidências numa única relação.
- **Não vinculado/dinâmico:**
  - `reason = dynamic` para `urlKind = dynamic`/`<dynamic>`; `reason = symbol_not_found` quando não há endpoint candidato;
  - nó `unresolved:http:<reason>:<sha256(httpMethod + "\n" + urlTemplate)[0:16]>`, `language = typescript`, `moduleKey` do caller, `layer = unresolved`, `derivation = direct`, `metadata = {reason, hint, expectedKind:"endpoint"}` com `hint = "<METHOD> <urlTemplate>"`, evidência = união dos call sites que compartilham o nó;
  - relação `fromKey = callerKey → toKey = unresolved`, `derivation = direct` (sem confidence/heurística), `attributes` com `matchKind = unlinked`, `discriminator`/chave conforme acima, evidência do call site;
  - diagnósticos `warning` produtor `correlator`/`2`: `HTTP_CALL_UNLINKED` (`details = {callerKey, httpMethod, urlKind, reason}`, path/span do primeiro evidence do call site) e `HTTP_CALL_AMBIGUOUS` (`details = {callerKey, httpMethod, urlKind, candidateCount}`). Nenhum diagnóstico copia `rawExpression`; `urlTemplate` é a URL normalizada (ou `<dynamic>`).

## 6. Cobertura agregada (`model.coverage.metrics`)

Objeto de inteiros ordenado, sem percentuais; persiste em `coverage` e alimenta a UI/regras:

- `worker.<language>.<métrica>`: cópia de toda métrica de `facts.coverage.metrics` de cada artefato (ex.: `worker.java.call_sites`, `worker.typescript.http_calls`). Snapshots Java-only têm só `worker.java.*`.
- `model.nodes`, `model.nodes.<kind>`, `model.unresolved_nodes`, `model.edges`, `model.edges.<kind>`, `model.evidence`, `model.diagnostics`, `model.flows`, `model.flow_steps`, `model.flows.truncated`, `model.findings` (0 na saída da correlação; atualizado pelo `RuleEngine` em F6b) e `correlation.interface_dispatch_edges`.
- `correlation.http_calls` (total de call sites TS processados), `correlation.http_calls_linked`, `correlation.http_calls_ambiguous`, `correlation.http_calls_unlinked`; invariante `total = linked + ambiguous + unlinked` (classificação por call site; `model.edges.http_calls` conta relações, inclusive uma por candidato ambíguo e uma por não vinculado).
- Chaves por kind só aparecem quando há ao menos um nó/relação daquele kind; as demais são sempre emitidas.

## 7. Flow builder (`builderVersion = "2"`)

- **Fluxos `backend`:** um fluxo por nó `endpoint` (ordenados por `key`), `scope = backend`, `key = flow:backend:<sha256(entryNodeKey)[0:24]>`, sem mudança de semântica em relação ao v1: raiz endpoint; segue `handled_by`; de função segue `calls`, `calls_external`, `reads`, `writes`; `depends_on`/`extends`/`implements`/`maps_to`/`renders` não entram.
- **Fluxos `e2e`:** um fluxo por nó frontend `ui_component` ou `function` com `language = typescript` que tenha ao menos uma relação `http_calls` de saída (ordenados por `key`), `scope = e2e`, `key = flow:e2e:<sha256(entryNodeKey)[0:24]>`. Raiz é o nó frontend; a partir de nó frontend (ui_component/função TS) o builder segue apenas `http_calls`; de endpoint segue `handled_by`; de função Java segue `calls`, `calls_external`, `reads`, `writes`; `unresolved` e demais kinds não têm saída. Ramos ambíguos geram um ramo por endpoint candidato; chamada não vinculada gera folha `unresolved` explícita.
- **Passos:** passo raiz `stepKey = s0` (`parentStepKey/viaEdgeKey/cycleTargetStepKey = null`, `depth = 0`, `branchIndex = 0`, `isPrimary = true`). Ordem DFS pré-determinística; `branchIndex` é o índice 0.. entre as arestas elegíveis do pai; o filho de índice 0 é o caminho principal (`isPrimary = parent.isPrimary && branchIndex == 0`), os demais são ramos visíveis.
- **Ordem de arestas:** prioridade de kind (`handled_by`/`http_calls` 0, `calls` 1, `calls_external` 2, `reads` 3, `writes` 4), depois `toKey`, `discriminator`, `key`.
- **Ciclos:** se o alvo já é ancestral no caminho atual, cria-se um passo com `cycleTargetStepKey` apontando o passo ancestral e **não se recursa**; o passo de ciclo tem `nodeKey` do alvo, `viaEdgeKey` da aresta e mesmo pai/depth como qualquer filho.
- **Orçamento:** `MAX_DEPTH = 24` e `MAX_STEPS = 256` por fluxo (`FlowBuilder`). Ao tentar exceder, para de expandir, marca `Flow.truncated = true` e emite diagnóstico `FLOW_TRUNCATED` (`warning`, produtor `flow-builder`, versão `"2"`, `details = {flowKey, entryNodeKey, maxDepth, maxSteps}`, mensagem `Fluxo backend|e2e truncado pelo orçamento de profundidade/passos`).
- Fluxos são **cache derivado** recomputável; o banco guarda `flow`/`flow_step` ligados ao run, nunca são fonte de verdade do grafo. O schema/banco já suportam `scope = e2e` sem migração.

## 8. Testes críticos

- `ModelCorrelationTest`: fatos e modelo validados contra `facts v0`/`model v0`, determinismo byte-a-byte e independência da ordem dos artefatos, layers backend/frontend, evidências/IDs/produtores dos dois workers, registro de evidências de `ruleFacts`, `interface-dispatch`, vínculo HTTP literal/template/ambíguo/não vinculado/dinâmico, cobertura agregada, fluxos backend/e2e (ramos, folhas, ciclos, orçamento), mapeamento de diagnósticos e goldens `fixtures/golden/backend-model.json` e `multi-model.json`.
- `MonorepoCorrelationTest` (F8a): executa os workers Java e TS reais sobre um snapshot do próprio Mirante e correlaciona múltiplos módulos backend (`mirante-backend`, `mirante-java-worker`) e frontend (`mirante-frontend`, `mirante-ts-worker`), validando modelo, endpoints, componentes, evidências relativas e cobertura.
- `FactsValidatorTest`: casos negativos de versão, linguagem, `httpCalls` (Java e TS), cobertura, nós/evidências/paths, relações/refs/inferred, `ruleFacts` (refs, enums, `inferred` sem heurística, `loopIds`, associações, paginação, config allowlist/evidência), diagnósticos e duplicidades → `FACTS_INVALID`.
- `FlowBuilderTest`: ordem/branchIndex/primary, ciclos, corte por profundidade e passos, endpoint sem handler, ausência de endpoints, raiz/ramos/folha `unresolved` em `e2e`, diagnóstico `FLOW_TRUNCATED` v2 e referência inexistente.
- `PersistenceIntegrationTest`: pipeline completo Java-only e multi-stack (dois artefatos, `adapters` Java+TS, versões 2/2), fluxos `e2e` e cobertura persistidos/consultáveis em SQL (detalhe em [persistencia.md](persistencia.md)).
