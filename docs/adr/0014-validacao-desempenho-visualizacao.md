# ADR-0014 — Validação de desempenho da visualização (React Flow + ELK)

- **Status:** Aceita
- **Data:** 2026-12-20
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0010](0010-visualizacao-e-ux.md) · [análise do spike F4c](../analises/2026-12-20-spike-desempenho-f4.md) · [produto.md](../produto.md)
- **Revisar quando:** o recorte real da Editalux (ou outro corpus) exceder os tetos de projeção, o orçamento de fluxo ≤ 1 s deixar de ser atendido, os limites de nós/relações mudarem ou uma nova biblioteca de layout/render for avaliada.

## Contexto

O ADR-0010 aceitou React Flow + ELK.js em Web Worker **com a ressalva** de validar o desempenho no spike de F4; se o orçamento de 300 nós/600 relações falhasse, o modo grafo migraria para Cytoscape.js mediante ADR novo. A F4c mediu os grafos nos tetos atuais (150/300, 300/600 e 400/800) e um fluxo de 256 passos (profundidade até 24), além de medir localmente `/neighbors` (≤ 300 ms p95) em fixture sintética calibrada pelos agregados da Editalux — o checkout local da Editalux não estava disponível no ambiente de implementação.

## Decisão

- **Manter React Flow (`@xyflow/react`) + ELK.js em Web Worker** para todas as visões do modelo e para o fluxo da operação; **não adotar Cytoscape.js** nesta fase.
- **Layout:** usar `elk.algorithm=layered`, direção `DOWN`, `elk.layered.considerModelOrder.strategy=NODES_AND_EDGES` e `elk.layered.nodePlacement.strategy=BRANDES_KOEPF`, com nós/relações normalizados e ordenados por id antes do envio ao worker e fallback local determinístico se o Worker falhar. `NETWORK_SIMPLEX` foi descartado: no mesmo grafo 300/600 o layout isolado levou ~18,6 s (UI 11,5 s) contra ~0,8 s de layout/1,54 s de UI com `BRANDES_KOEPF`.
- **Orçamentos validados:** fluxo de 256 passos renderiza em mediana 836 ms (p95 843 ms, ≤ 1 s do `produto.md`); grafos 150/300, 300/600 e 400/800 renderizam completos em ~0,96 s / 1,54 s / 1,79 s de mediana; vizinhança local em fixture com 400 relações tem p95 38 ms (≤ 300 ms). O harness `npm run test:perf` fica fora do gate/CI (tempo não é check de merge); a evidência datada mora em `docs/analises/`.
- **Limitação registrada:** a validação usa fixture sintética nos tetos de projeção e limites do builder, calibrada pelos agregados públicos da Editalux, porque o checkout local não estava acessível. Reexecutar o harness contra um recorte real quando disponível; se o recorte real falhar o orçamento de forma material, abrir novo ADR avaliando Cytoscape apenas para o modo grafo, preservando as projeções e listas textuais.

## Consequências

- O modo grafo continua com nós customizados/React e acessibilidade híbrida (lista textual + painel), sem nova dependência de canvas.
- A estratégia `BRANDES_KOEPF` mais a normalização de entrada mantêm o layout determinístico e reduzem o custo do layout em grafos com muitos ciclos/ramificações sem mudar o contrato das projeções.
- O orçamento de fluxo ≤ 1 s e o teto de 400 nós/800 relações têm evidência reproduzível; CI não fica sensível a ruído de tempo.
- A ausência do recorte real da Editalux fica explícita na análise/estado; qualquer conclusão sobre corpus maior exige nova medição antes de mudar limites.

## Alternativas descartadas

- **Cytoscape.js como fallback imediato:** não foi necessário — o gargalo era a estratégia de posicionamento do ELK, não o React Flow; trocar acrescentaria dependência, canvas e perda de ergonomia React sem ganho comprovado.
- **Manter `NETWORK_SIMPLEX`:** posicionamento de melhor qualidade teórica em alguns grafos, mas custo proibitivo (~18,6 s no layout 300/600) para o orçamento interativo.
- **Layout na thread principal ou sob demanda manual:** bloquearia a UI; o Web Worker existente resolve sem novo contrato.
- **Gate de tempo no CI:** ruído de runners tornaria o pipeline instável; o harness reproduzível + análise datada é a evidência adequada nesta fase.
