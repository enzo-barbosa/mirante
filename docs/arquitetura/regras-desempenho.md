---
status: ativo
dono: arquitetura
atualizado: 2026-12-21
revisar_quando: uma regra, versão, categoria, confiança, fingerprint, template, diagnóstico ou métrica do motor mudar; uma nova regra entrar no registro
---

# Arquitetura — Regras de desempenho e achados

Dono único do **catálogo de regras determinísticas** (`PERF-001`…`PERF-005`), do registro versionado, do `rulesetVersion`, da política de confiança/diagnósticos do motor e dos templates de achado. A forma executável do achado está em [`model v0`](../../contracts/schemas/model/v0/model.schema.json) (`$defs/Finding`) e a semântica canônica em [modelo-arquitetural.md](modelo-arquitetural.md) §6–§7; a persistência e a API `/findings` em [persistencia.md](persistencia.md); os fatos de entrada (`ruleFacts`) em [analisadores.md](analisadores.md) §2.3 e [ADR-0015](../adr/0015-fatos-para-regras-de-desempenho.md). Decisões estruturais em [ADR-0006](../adr/0006-regras-desempenho-e-achados.md). Status em [estado.md](../estado.md).

## 1. Fronteira e determinismo

- O motor roda no backend **após a correlação e antes da publicação**, no estágio `applying_rules`; lê o modelo em memória (nós, relações, fluxos, evidências) e os `ruleFacts` dos fatos Java (F6a). Não lê snapshot, não faz rede, não usa relógio, aleatório, locale dependente do ambiente ou LLM.
- O motor não altera nós/relações/fluxos/evidências canônicas; acrescenta `findings[]`, diagnósticos do motor e métricas de cobertura, e devolve o `rulesetVersion` para `analysis_run.versions`.
- **Isolamento de falha:** exceção inesperada em uma regra vira `Diagnostic` `RULE_ERROR` (produtor `rule-engine`/versão `1`) e as demais regras continuam; schema/contrato de fatos inválido continua derrubando o run (`FACTS_INVALID`). Um achado gerado fora do contrato (metadado divergente, evidência/anchor inexistente, campos obrigatórios ausentes) é tratado como falha da regra (`RULE_ERROR`), não é publicado.
- Determinismo: regras executadas em ordem de `id`; achados ordenados por `(ruleId, key)`; âncoras e evidências ordenadas/deduplicadas; mapas de `inputs` ordenados; mesma entrada + versão do registro = mesmos bytes. `low` nunca vira `Finding` (§3).

## 2. Registro, catálogo e `rulesetVersion`

| `id` | `slug` | `version` | `category` | `confidence` |
|---|---|---|---|---|
| `PERF-001` | `query-in-loop` | `1` | `risk_pattern` | `high` com alvo resolvido/CRUD Spring Data; `medium` em fallback inferido; `low` descartado |
| `PERF-002` | `lazy-association-in-loop` | `1` | `risk_pattern` | `medium` |
| `PERF-003` | `sequential-independent-calls` | `1` | `opportunity` | `medium` |
| `PERF-004` | `unpaginated-collection-endpoint` | `1` | `risk_pattern` | `high` |
| `PERF-005` | `external-call-inside-transaction` | `1` | `risk_pattern` | `high` via proxy; `medium` com auto-invocação/ambiguidade; `low` descartado |

- O registro executável é `com.mirante.rules.RuleRegistry`; um teste de contrato garante paridade **registro ↔ tabela deste doc ↔ fixtures**.
- `rulesetVersion = sha256(join("\n", sorted(id + "@" + version)))[0:16]` (hex minúsculo); é gravado em `analysis_run.versions.rulesetVersion` e devolvido por `GET /api/runs/{runId}`. Para o registro atual (`PERF-001@1`…`PERF-005@1`), o valor é `7b9b1d60dfe27986`; mudar versão de uma regra ou adicionar/remover regra muda o hash.
- `key` do achado é o fingerprint estável: `finding:<ruleId>:<sha256(ruleId + "\n" + logicalAnchorKey)[0:24]>`. `logicalAnchorKey` é definido por regra (§4) com chaves lógicas de nós/relações (nunca linha/coluna, caminho absoluto, timestamp ou ordem de execução).

## 3. Confiança, diagnósticos, cobertura e âncoras

- **Confiança:** `high` exige elos diretos/resolvidos ou CRUD Spring Data de alta confiança; `medium` documenta premissa ou elo inferido/ambíguo; `low` **não emite `Finding`**. Cada regra pode devolver candidatos `low`; o motor os descarta, agrega por regra e registra diagnóstico `RULE_LOW_CONFIDENCE` (`warning`, `producerId=rule-engine`, `producerVersion=1`, `details={ruleId, skipped}`) e métricas `rules.skipped_low_confidence`/`rules.skipped_low_confidence.<ruleId>`.
- **Erro de regra:** `RULE_ERROR` (`warning`, mesmo produtor, `message="Falha ao executar regra <id>"`, `details={ruleId, errorType}`), sem stacktrace/mensagem arbitrária de exceção.
- **Evidências e âncoras:** todo `Finding` tem `evidenceIds` não vazio referenciando evidências existentes em `model.evidence` (adapter do worker ou correlator); F6a registra as evidências de `ruleFacts` na correlação e as regras as resolvem por localização+produtor. Não há localização sintética. `anchors.nodeKeys`/`edgeKeys`/`flowKeys` só referenciam chaves existentes no modelo; listas são ordenadas e únicas.
- **Cobertura do motor:** o motor atualiza `model.findings`, `model.diagnostics`, adiciona `rules.evaluated`, `rules.errors`, `rules.skipped_low_confidence` e `rules.findings.<ruleId>` (e `rules.errors.<ruleId>`/`rules.skipped_low_confidence.<ruleId>` quando >0). A cobertura é persistida pelo pipeline junto com o modelo.
- **Categoria:** a do registro; impacto/severidade numérica não existem no v0. `title`, `summary`, `assumptions`, `verification`, `recommendation`, `refutation` são templates determinísticos em pt-BR; `inputs` registra chaves/dados usados, nunca literais de argumentos, texto de query ou segredos.

## 4. Catálogo

### `PERF-001` — `query-in-loop`

- **Detecção:** `callSites` (`edgeKind=calls`) cujo `loopIds` contém ao menos um laço com `iteratesCollection=true` e cujo `targetKey` é função de repositório (estereótipo `repository` ou aresta `reads`/`writes`) existente no modelo. Chamada na expressão iterável de `foreach` (fora do corpo) não tem `loopIds` e não dispara. Agrupa por `(callerKey, targetKey)`; âncoras `nodeKeys=[callerKey,targetKey]` + relações `calls` do par; evidências = call site + laços.
- **Fingerprint lógico:** `callerKey + "\n" + targetKey`.
- **Título/resumo:** “Consulta a repositório dentro de laço” / “A função `<caller>` chama `<target>` dentro de um laço que itera uma coleção; cada iteração pode executar uma consulta ao banco.”
- **Premissa/refutação:** cada iteração pode consultar o banco sem cache/batch; refuta se coleção limitada + cache/batch equivalente. **Verificação:** contar consultas por requisição e medir o laço com/sem a consulta repetida. **Recomendação:** mover a consulta para fora do laço ou buscar em lote; riscos de volume/filtros/ordenação. **Confiança:** `resolved` ou `inferred` `high`/`spring-data-crud` → `high`; outro `inferred` → `medium`; `low`/`direct` não emite.

### `PERF-002` — `lazy-association-in-loop`

- **Detecção:** `associationAccesses` com `fetch=LAZY` em função existente, com ao menos um `loopId` cujo laço tem `iteratesCollection=true`, e associação correspondente `LAZY` no `ruleFacts.associations`. **Ignora** se houver `RepositoryQueryFact` com `joinFetch=true` ou `entityGraph=true` que leia tabela mapeada (`maps_to`) do tipo dono; sem tabela mapeada no modelo, qualquer query com `joinFetch`/`@EntityGraph` suprime de forma conservadora. `EAGER` e acesso fora de laço não disparam. Agrupa por `(functionKey, ownerTypeKey, associationName)`; âncoras `functionKey`/`ownerTypeKey`; evidências = acesso + associação + laço.
- **Fingerprint lógico:** `functionKey + "\n" + ownerTypeKey + "\n" + associationName`.
- **Título/resumo:** “Acesso a associação LAZY dentro de laço” / associação LAZY acessada em laço pode disparar consulta adicional por iteração. **Premissa:** LAZY + contexto aberto; **refutação:** associação já carregada/batch fetch configurado. **Verificação:** contar SQL por requisição e comparar com join fetch/`@EntityGraph`. **Recomendação:** carregar antecipadamente; riscos de volume e impacto em outros fluxos. **Confiança:** `medium`.

### `PERF-003` — `sequential-independent-calls`

- **Detecção:** chamadas `standalone=true`, sem `loopIds`, no mesmo `blockId`, em função existente com `transactional=false`, cujo alvo é `external_service` (`calls_external`) ou leitura de repositório (`calls` para função de repositório com aresta `reads`). Considera sequências consecutivas na ordem dos call sites; quebra a sequência quando a chamada seguinte usa símbolo atribuído por chamada anterior (`usedSymbols ∩ assignedSymbols`). Agrupa sequências com ≥2 chamadas por `(callerKey, sequência de targets)`; âncoras = caller + targets + relações correspondentes; evidências = call sites + relações.
- **Fingerprint lógico:** `callerKey + "\n" + join("\n", targetKeys na ordem)`.
- **Título/resumo:** “Chamadas independentes em sequência” / função executa N chamadas independentes em sequência para `<alvos>`. **Premissa:** independentes e idempotentes; **refutação:** dependência de estado/ordem/efeitos colaterais. **Verificação:** medir latência e comparar paralelo/combinação sob carga. **Recomendação:** combinar em operação em lote ou paralelizar; riscos de concorrência/limites e semântica de erro parcial. **Confiança:** `medium`.

### `PERF-004` — `unpaginated-collection-endpoint`

- **Detecção:** nó `endpoint` com `handled_by` para função existente cujo `FunctionFact` tem `returnsCollection=true`; fluxos `backend` do endpoint (ou alcançabilidade equivalente no grafo se o fluxo não existir) contêm aresta `reads` para tabela cuja função leitora **não** tem em `repositoryQueries.paginationKinds` nenhum de `pageable`, `page`, `slice`, `limit`, `first`, `top` (`sort` isolado é ordenação, não limite). Sem leitura ou com todas as leituras limitadas não dispara. Agrupa por endpoint; âncoras = endpoint + handler + funções/tabelas lidas + relações `handled_by`/`reads` + `flowKeys`.
- **Fingerprint lógico:** `endpointKey`.
- **Título/resumo:** “Endpoint de coleção sem paginação ou limite” / endpoint retorna coleção e lê tabelas sem paginação/limite demonstrável. **Premissa:** coleção exposta sem parâmetro/limite e fluxo alcança a leitura sem limite; **refutação:** tabela comprovadamente limitada ou limite fora do fluxo. **Verificação:** medir volume, tempo, memória e tamanho da resposta com volume representativo. **Recomendação:** paginação por cursor/offset com limite máximo e ordenação estável, ou limite explícito; riscos de compatibilidade/desempenho de offset. **Confiança:** `high`.

### `PERF-005` — `external-call-inside-transaction`

- **Detecção:** parte de `FunctionFact.transactional=true`; percorre relações `calls` no modelo (limite de profundidade 24, sem ciclos) e para em fronteira assíncrona (`edge.attributes.mode=async` ou função alvo com `async=true`). Alcançando `calls_external`: alvo `external_service` gera candidato; alvo não resolvido gera candidato `low` (descartado pelo motor). Agrupa por `(entryFunctionKey, externalTargetKey)`; âncoras = nós/relações do caminho; evidências = relações/nós do caminho + evidência do call site externo.
- **Fingerprint lógico:** `entryFunctionKey + "\n" + externalTargetKey`.
- **Título/resumo:** “Chamada externa dentro de transação” / função transacional alcança chamada externa sem fronteira assíncrona. **Premissa:** proxy Spring ativo e chamada síncrona na mesma transação; **refutação:** auto-invocação sem proxy ou fronteira assíncrona/configuração que encerre a transação. **Verificação:** medir duração da transação e chamadas externas, retenção de conexões/locks e testar latência/timeout. **Recomendação:** mover chamada para fora da transação ou usar assíncrono/outbox com idempotência; riscos de compensação/consistência/retentativas. **Confiança:** `high` quando alvo é `external_service`, todas as `calls` do caminho são `resolved` e não há chamada de outro método do mesmo tipo ao método de entrada (auto-invocação); `medium` caso contrário; `low` para alvo não resolvido.

## 5. Testes críticos

- `RuleEngineTest`/testes por regra: positivos e negativos de cada receita, determinismo byte-a-byte, fingerprint estável, `low` descartado com diagnóstico/cobertura, `RULE_ERROR` isolado, evidências/âncoras válidas e paridade registro↔doc↔fixtures.
- `RuleEngineWorkerFixtureTest` e integração de pipeline/fila: `rule-facts-demo` real do worker Java produzindo achados via `facts v0` → correlação → `applying_rules`; `rulesetVersion` em `versions`, `summary.findings`, `model.findings` e diagnósticos atualizados.
- `PersistenceIntegrationTest`: linhas em `finding`, `finding_anchor`, `finding_evidence`, mapeamento de evidências/âncoras, rollback/cascata.
- `ApiIntegrationTest`: `GET /api/runs/{runId}/findings` completo ordenado por `(ruleId, key)`, evidências `ev-…` abrindo `/evidence/{id}/snippet`, erros 401/404/409 e ausência de endpoint separado de detalhe.
