# ADR-0004 — Modelo arquitetural v0 e taxonomia de evidência

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0005](0005-persistencia-e-consulta.md) · [ADR-0006](0006-regras-desempenho-e-achados.md) · [ADR-0007](0007-camada-ia-e-recuperacao.md) · [modelo-arquitetural.md](../arquitetura/modelo-arquitetural.md) · [glossario.md](../glossario.md)
- **Revisar quando:** um kind, relação, campo, enum ou nível de confiança precisar mudar; ou a taxonomia de evidência não distinguir com clareza fato, inferência e hipótese.

## Contexto

O produto precisa de um contrato canônico que os analisadores produzam, a persistência guarde, as regras consumam, a IA cite e a UI desenhe — com evidência verificável e sem confundir fato, inferência e hipótese. O grafo inteiro é grande demais para a UI; a procedência de cada relação precisa ser explicável; o modelo precisa acomodar runtime no futuro sem misturar com o estático; e os nomes técnicos (schema/código) e os termos de produto (docs/UI) precisam ser estáveis e sem sinônimos.

## Decisão

- **Contrato único v0**, com forma executável em [`contracts/schemas/model/v0/model.schema.json`](../../contracts/schemas/model/v0/model.schema.json) e semântica em [modelo-arquitetural.md](../arquitetura/modelo-arquitetural.md). O schema vence em caso de divergência.
- **Idioma e vocabulário:** schema/API/código e valores de enum em inglês; docs/UI em pt-BR com termo único mapeado no [glossário](../glossario.md); termo novo exige verbete (e ADR se estrutural).
- **Nós:** `module`, `type`, `function`, `ui_component`, `endpoint`, `table`, `external_service`, `unresolved` (mais `message_channel` reservado). Modelamos **todos** os `type`/`function` resolvidos de Java e os `ui_component`/funções relevantes de TS; projeções filtram o ruído. Endpoints, tabelas e serviços externos são nós de primeira classe; `unresolved` é nó explícito com motivo e dica; hierarquia por `parentKey`/`moduleKey`, não por aresta; `layer` é atributo derivado.
- **Relações:** `depends_on`, `extends`, `implements`, `calls`, `handled_by`, `http_calls`, `reads`, `writes`, `maps_to`, `calls_external`, `renders` (mais `publishes`/`consumes` reservados). `imports` não é aresta própria (vira `depends_on` com mecanismo `import`); dependências entre módulos e contagens são projeções, não arestas canônicas. Ambiguidade gera uma relação `inferred` por candidato.
- **Chaves:** `key` determinística e estável (`<kind>:<escopo>:<identidade>`), sem linha/coluna, sem caminho absoluto, sem ID aleatório; relação única por `(fromKey, toKey, kind, discriminator)` com ocorrências nas evidências; achado com fingerprint por âncoras lógicas sem linha/coluna.
- **Fluxos:** derivados em DAG cacheado por análise (`Flow`/`FlowStep`) com `entryNodeKey` (ponto de entrada é capacidade derivada, não kind), `scope` (`backend`/`e2e`), caminho principal, ramificações, ciclos/truncamento marcados e `builderVersion`; recomputáveis, não fonte de verdade.
- **Achados:** `Finding` separado do grafo, com `ruleId`/`ruleVersion`, categoria (`structural_fact`, `risk_pattern`, `opportunity`, `hypothesis` reservada ao runtime), confiança qualitativa (`high`/`medium`/`low`; `low` não emite), âncoras, evidências, premissas, verificação, recomendação estruturada, refutação e insumos; sem severidade/impacto numérico no v0. `Explanation` (IA) é artefato à parte.
- **Evidência e derivação:** `Evidence` = `path` relativo + span + produtor/versão, sem duplicar código; derivação `direct` (constatado), `resolved`, `inferred` (com `heuristicId`/`heuristicVersion` e confiança) e `observed_runtime` (overlay futuro). Nenhum nó/relação/achado sem evidência; fluxos/agregados apontam para o que os origina; LLM nunca é produtor de evidência. `Diagnostic` e `Coverage` registram limites e números calculados.
- **Versionamento:** `modelVersion = v0` gravado no run junto das versões de adapters/correlação/ruleset; mudança incompatível gera nova versão de schema e ADR; runs antigos ficam na sua versão ou são reprocessados dos fatos/snapshot, nunca migrados à mão.

## Consequências

- O volume de nós cresce (todos os tipos/funções); a UI só lida com projeções limitadas e o banco precisa de índices adequados (ADR-0005).
- Toda heurística precisa de id/versão e toda inferência carrega confiança; testes de contrato e fixtures passam a ser obrigatórios.
- Mudanças de schema são deliberadas e versionadas; não há campo "livre" fora de `metadata`/`attributes`/`inputs` validados.
- O mesmo contrato serve à persistência, às regras, à UI e ao contexto da IA, evitando traduções divergentes.
- Fluxos e visões por nível podem ser recalculados quando o builder muda, sem tocar no canônico.

## Alternativas descartadas

- **Modelo por classe/import apenas:** não representa operação, endpoint, tabela nem fluxo ponta a ponta.
- **Guardar `unresolved` só em diagnóstico:** lacunas sumiriam do grafo e da navegação; cobertura ficaria opaca.
- **Documento JSONB único por análise como contrato:** consultas por nó/vizinho/fluxo/achado ficariam caras e sem integridade referencial.
- **Confiança numérica e severidade de impacto estático:** falsa precisão; impacto só com runtime.
- **IDs baseados em linha/coluna ou UUID aleatório:** quebram comparação entre análises e supressão.
- **Grafo extraído por LLM (estilo GraphRAG):** caro, não determinístico e sem evidência auditável; o grafo vem de parsers.
- **Relação genérica "relaciona-se com":** perde semântica de fluxo/dados e dificulta regras e leitura.
