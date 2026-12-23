---
status: ativo
dono: arquitetura
atualizado: 2026-12-23
revisar_quando: um kind, relação, campo de fluxo/achado/evidência ou nível de confiança mudar; nova versão de schema
---

# Modelo arquitetural — v0

Contrato semântico do que uma análise produz. A forma executável é o JSON Schema [`contracts/schemas/model/v0/model.schema.json`](../../contracts/schemas/model/v0/model.schema.json); quando os dois divergirem, o schema vence e este documento é corrigido. Vocabulário pt-BR ↔ schema está em [glossário](../glossario.md); decisão e alternativas em [ADR-0004](../adr/0004-modelo-arquitetural-e-evidencia.md).

## 1. Camadas

```
Fatos normalizados (workers)  ──▶  Modelo arquitetural (nós, relações, fluxos)  ──▶  Achados (regras)
                                              │
                             Evidências, Diagnósticos e Cobertura acompanham tudo
Visões por nível = projeções do modelo · Fluxos = DAG derivado e cacheado
```

- **Fatos** são o que cada worker extrai dos arquivos (declarações, anotações, chamadas em um ponto do código, imports, migrations, configuração). Ficam em artefato `facts.json` versionado no volume do run; permitem re-correlacionar e reaplicar regras sem reparsear.
- **Modelo** é o grafo canônico de uma `AnalysisRun`: nós, relações, fluxos (cache derivado), achados, evidências, diagnósticos e cobertura. É imutável depois de publicado.
- **Achados** são agregados separados das regras; referenciam âncoras e evidências, mas não são nós do grafo.
- **Visões por nível e fluxos são derivados** — nunca um segundo grafo nem segunda fonte de verdade. O LLM não cria nó, relação, fluxo, achado ou evidência.

## 2. Identidade e chaves

- Todo nó tem `key` determinística e estável ao longo do tempo, com o formato conceitual `<kind>:<escopo>:<identidade>`; exemplos ilustrativos (o formato canônico por adapter nasce em `analisadores.md`, F2): `type:java:com.editais.service.ChatService`, `function:java:com.editais.service.ChatService#enviar(java.lang.Long)`, `ui_component:ts:frontend/src/pages/Chat.tsx#Chat`, `endpoint:http:POST:/api/conversas/{id}/mensagens`, `table:postgres:public.edital`, `module:maven:com.editais:backend` e `module:frontend:web`.
- **Linha/coluna, caminho absoluto, ID aleatório e surrogado de banco não entram na `key`.** Mover código de arquivo/linha sem mudar a identidade lógica preserva a chave.
- **Relação** tem `key` única dentro do run, derivada de `(fromKey, toKey, kind, discriminator)`; ocorrências repetidas no mesmo par ficam nas evidências, não duplicam a relação.
- **Achado** tem `key` = fingerprint de `(ruleId, âncoras lógicas normalizadas)` sem linha/coluna, estável entre análises e runs para permitir supressão/diff futuros.
- No JSON canônico, relações e fluxos referenciam nós por `key` (`fromKey`, `toKey`, `entryNodeKey`…). IDs internos de banco são detalhe de persistência.

## 3. Nós

Campos comuns (todos obrigatórios no schema salvo indicação): `key`, `kind`, `name`, `derivation`, `evidenceIds` (≥ 1); opcionais: `qualifiedName`, `language`, `moduleKey`, `parentKey`, `layer`, `confidence` e `metadata` (objeto específico do `kind`). Hierarquia de símbolos usa `parentKey` (tipo → função) e agrupamento usa `moduleKey`; **contenção não é aresta**. `layer` é atributo derivado (ex.: `frontend.ui`, `backend.controller`, `backend.service`, `backend.repository`), nunca `kind`.

| `kind` | Representa | `metadata` típico (validado por kind) |
|---|---|---|
| `module` | Agrupamento estrutural: módulo Maven, workspace/pacote do frontend, agrupamento derivado declarado | `path`, `derivationSource` (maven, frontend_package, derivado) |
| `type` | Classe, interface, record, enum ou anotação | `symbolKind`, `stereotype` (controller, service, repository, entity, configuration, client, job, listener, unknown), `annotations` |
| `function` | Método Java ou função TS, inclusive construtor | `ownerKey`, `signature` (nome + tipos de parâmetro quando resolvíveis), `visibility`, `isStatic`, `isConstructor` |
| `ui_component` | Componente React; pode trazer `route` como metadado quando detectável | `exportName`, `path`, `propsType`, `route` |
| `endpoint` | Operação HTTP exposta pelo backend | `httpMethod`, `path` normalizado (`/api/conversas/{id}/mensagens`), `framework` |
| `table` | Tabela do banco | `schema`, `name`, `columns`, `origin` (migration ou inferida de entidade) |
| `external_service` | Sistema externo integrado | `name`, `host`/`baseUrl` normalizada, `category` (http_api, email, payment, storage, government, unknown), `protocol` |
| `unresolved` | Alvo que não foi resolvido | `reason` (`symbol_not_found`, `ambiguous`, `dynamic`, `unsupported`), `hint` (expressão original), `expectedKind` |

Regras:

- **Modelamos todos os `type` e `function` resolvidos** de Java e todos os `ui_component`/funções relevantes de TS; o ruído é filtrado nas projeções, não escondido na extração.
- **Múltiplos módulos:** um run pode conter vários nós `module` e vários `moduleKey` (módulos Maven e workspaces frontend) simultaneamente, sem misturar identidades; cada nó, relação e evidência pertence ao módulo/workspace de origem e mantém caminho relativo à raiz do snapshot (ADR-0017). Projeções/visões agregam por módulo; o modelo canônico não ganha aresta de contenção entre módulos.
- **`unresolved` é nó de primeira classe:** quando uma chamada, injeção ou vínculo não resolve, a relação aponta para ele com a razão e o trecho de origem — nada some.
- `message_channel` (fila/tópico) está **reservado para o futuro**; no MVP a assincronia é atributo de relação.

## 4. Relações

Campos comuns: `key`, `kind`, `fromKey`, `toKey`, `discriminator`, `derivation`, `evidenceIds` (≥ 1), `attributes`; `confidence`, `heuristicId` e `heuristicVersion` são exigidos quando `derivation = inferred`. A direção é sempre de quem depende/chama para o alvo.

| `kind` | De → para | Significado | `attributes` típicos |
|---|---|---|---|
| `depends_on` | `type`/`ui_component`/`function` → `type`/`function`/`ui_component` | Dependência resolvida de tipo/importação/injeção | `mechanism`: `injection`, `import`, `type_ref` |
| `extends`, `implements` | `type` → `type` | Herança / interface implementada | — |
| `calls` | `function` → `function` | Chamada resolvida | `mode`: `sync`/`async`; `dispatch`: `direct`/`interface`/`proxy` |
| `handled_by` | `endpoint` → `function` | Método que atende o endpoint | — |
| `http_calls` | `ui_component`/`function` → `endpoint` | Chamada HTTP do frontend ao endpoint | `httpMethod`, `urlTemplate`, `matchKind`; parâmetros/payload quando extraíveis |
| `reads`, `writes` | `function` → `table` | Acesso a dados | `operation` (`select`, `insert`, `update`, `delete`, `any`), `via` (`derived_query`, `query`, `native`, `jpa_method`, `unknown`) |
| `maps_to` | `type` (entidade) → `table` | Mapeamento ORM/nome de tabela | `via` (`table_annotation`, `naming_strategy`, `migration_match`) |
| `calls_external` | `function` → `external_service` | Integração externa | `protocol`, `httpMethod`, `target` (host/path literal), `client` |
| `renders` | `ui_component` → `ui_component` | Composição JSX (um componente renderiza outro) | — |

Regras:

- **Não são arestas canônicas:** dependência agregada entre módulos (projeção), contagem de chamadas, ligação de fluxo (passo derivado) e qualquer métrica de runtime (overlay futuro).
- **`imports` não é aresta própria:** vira `depends_on` com `mechanism: import` apenas quando usada por um símbolo — o grafo é semântico, não um grafo de arquivos.
- Chamadas ambíguas geram **uma relação `inferred` por candidato**, com confiança menor e a mesma evidência; os candidatos ficam visíveis, não se escolhe um em silêncio.
- `publishes`/`consumes` (mensageria) ficam reservados para quando houver `message_channel`.

## 5. Fluxos

- **Fluxo** (`Flow`) é derivado e recomputável do grafo; pode ser pré-computado e cacheado por análise com `builderVersion`. Não é fonte de verdade: se o builder mudar, os fluxos do run são regenerados sem alterar o modelo canônico.
- **Ponto de entrada** é capacidade derivada, não `kind`: um `endpoint` (fluxo `backend`) ou `ui_component`/`function` do frontend que origina `http_calls` (fluxo `e2e`).
- `Flow`: `key`, `entryNodeKey`, `scope` (`backend`/`e2e`), `builderVersion`, `truncated` e `steps[]`. `FlowStep`: `stepKey`, `parentStepKey`, `nodeKey`, `viaEdgeKey` (nulo em ciclo/raiz), `depth`, `branchIndex`, `isPrimary`, `cycleTargetStepKey`.
- É um **DAG de passos**, não lista linear: caminho principal marcado em `isPrimary`, ramificações por `parentStepKey`/`branchIndex`, ciclos/recursão truncados e marcados (`cycleTargetStepKey`), profundidade e número de passos limitados por orçamento com `truncated = true` quando cortado.

## 6. Achados

`Finding`: `key` (fingerprint), `ruleId`, `ruleVersion`, `category`, `confidence`, `title`, `summary`, `anchors` (`nodeKeys`, `edgeKeys`, `flowKeys`), `evidenceIds` (≥ 1), `assumptions[]`, `verification[]`, `recommendation` (`action`, `expectedBenefit`, `risks[]`), `refutation[]`, `inputs` (dados que a regra usou).

- **Categoria** diz o que o achado é: `risk_pattern` (padrão de risco que depende de validação), `structural_fact` (constatação estrutural), `opportunity` (melhoria possível), `hypothesis` (**reservada ao runtime; não emitida no MVP**). **Confiança** (`high`/`medium`/`low`) é a confiabilidade da detecção estática: `low` não emite achado, vira diagnóstico de cobertura.
- **Sem severidade/impacto numérico no v0:** impacto real só com runtime; a UI não inventa criticidade.
- `title`, `summary`, `recommendation` são **determinísticos**, em pt-BR, gerados por template da regra. `verification` diz o que medir e o resultado esperado; `refutation` diz o que desfaria o achado; `inputs` registra os fatos usados.
- **Explicação da IA** é artefato separado (`Explanation`), ligado à análise e às evidências, com versão de modelo/prompt/manifesto de contexto; ela pode detalhar o achado, mas não criá-lo, apagá-lo nem reclassificá-lo. Contrato em [ia.md](ia.md) e [`Explanation` v0](../../contracts/schemas/ai/v0/explanation.schema.json).

## 7. Evidência, derivação, confiança e diagnóstico

- **Evidência** (`Evidence`): `id`, `path` relativo ao snapshot, `startLine`/`startCol`/`endLine`/`endCol`, `sourceType` (`code`, `config`, `migration`, `manifest`), `producerType` (`adapter`, `correlator`, `rule`), `producerId`, `producerVersion`. É deduplicada por localização + produtor. O trecho exibido (`Snippet`) é lido do snapshot pelo span; código não é duplicado no modelo. Valores de configuração só entram por allowlist e nunca incluem segredos.
- **Derivação** de nó/relação: `direct` (constatado em sintaxe/configuração), `resolved` (resolução semântica determinística), `inferred` (correlação heurística com `heuristicId`/`heuristicVersion` e confiança), `observed_runtime` (overlay futuro, nunca misturado ao estático). Confiança é `high`, `medium` ou `low`.
- **Nenhum nó, relação ou achado existe sem evidência.** Fluxos e agregados derivados apontam para as relações que os originam. O LLM nunca é produtor de evidência — apenas cita evidências existentes.
- **Diagnóstico** (`Diagnostic`): `code` catalogado, `severity` (`info`/`warning`/`error`), `message`, produtor, localização opcional e `details`; registra limites da análise (arquivo ignorado, parse falhou, alvo não resolvido, regra falhou) em vez de silenciá-los. **Cobertura** (`Coverage`) é um objeto de métricas inteiras calculadas (arquivos, endpoints, chamadas resolvidas, vínculos, entidades, `unresolved`), nunca digitadas à mão.

## 8. Versionamento

- O schema do modelo tem versão (`modelVersion = "v0"` em [`contracts/schemas/model/v0`](../../contracts/schemas/model/v0/model.schema.json)); cada `AnalysisRun` grava a versão do modelo, dos adapters, da correlação e do ruleset.
- **Mudança incompatível** (remover/renomear campo, `kind`, relação ou enum; mudar semântica) ⇒ nova versão de schema e ADR novo; runs antigos continuam legíveis na sua versão ou são reprocessados a partir de fatos/snapshot. **Não migramos runs históricos à mão.**
- Toda mudança de schema/contrato vem com atualização do doc dono, do JSON Schema e dos testes de contrato.

## 9. Fora do modelo v0, de propósito

- Fluxo de dados dentro de métodos (def-use, argumentos, retornos) — fica nos **fatos** e alimenta as regras, não vira aresta do grafo.
- Estatísticas, diagnósticos e cobertura — tabelas/contratos próprios.
- Runtime/OTel — overlay futuro indexado a chaves de nós/arestas, com versão própria.
- Explicações da IA — artefato separado com manifesto de contexto.
- Arestas agregadas por módulo/nível — projeções calculadas, nunca armazenadas como canônicas.
- `message_channel` e relações `publishes`/`consumes` — reservados.
