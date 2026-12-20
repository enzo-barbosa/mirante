# Spike de desempenho do grafo e do fluxo — F4c

> **Data:** 2026-12-20
> **Status:** registrado; evidência para o [ADR-0014](../adr/0014-validacao-desempenho-visualizacao.md)
> **Natureza:** snapshot datado (não é dono de regra). Usa fixture sintética calibrada pelos agregados públicos da Editalux; nenhum código-fonte, segredo, caminho ou nome interno da Editalux é reproduzido.

## 1. Pergunta e método

O React Flow + ELK.js em Web Worker (ADR-0010) renderiza as projeções nos tetos atuais (exploração inicial 150 nós/300 relações, ampliável a 400/800; limiar de avaliação 300 nós/600 relações) e um fluxo no limite do builder (256 passos, profundidade máxima 24) dentro do orçamento de **≤ 1 s** de `produto.md`? A consulta de vizinhança permanece **≤ 300 ms p95**?

- **Frontend:** `frontend/perf/index.html` + `frontend/perf/bench.tsx`, dirigido por `frontend/e2e/perf/spike.spec.ts`; comando reproduzível `cd frontend && npm run test:perf` (não entra no gate/CI para evitar flakiness de tempo). O timer começa antes do primeiro render do componente de benchmark e termina quando o DOM contém exatamente os nós e relações esperados do React Flow (e os passos do fluxo na lista textual). São 5 execuções por cenário; mediana, p95 e máximo.
- **Ambiente:** Linux x86_64, 8 vCPUs (AMD Ryzen 5 7520U), Node 24.18.0, Vite 6.4 em modo dev, Playwright 1.66.1, Chromium/Chrome for Testing 161.0.8219.4 headless, perfil Desktop Chrome.
- **Grafos:** projeção genérica com `kind`s variados, relações `calls`/`writes`/`calls_external`/`depends_on`/`maps_to`, `inferred` e `async` alternados, contagens exatas de nós/relações; layout ELK determinístico em Web Worker + React Flow.
- **Fluxo:** 256 passos em ramos com profundidade até 24 (limites `FlowBuilder.MAX_STEPS`/`MAX_DEPTH`), principal, `inferred` e `async`, renderizado pela `FlowsView` real (DAG + lista textual ordenada + painel).
- **Vizinhança:** medida local com o backend real + PostgreSQL 17 via Testcontainers (teste temporário descartado, não versionado): 1 nó central com 200 folhas e 400 relações `calls` (`derivation=resolved`, `mode=sync`), `GET /api/runs/{runId}/neighbors?key=<hub>&direction=out&limit=200` pelo cliente HTTP Java; 5 aquecimentos + 30 medições, após login local de teste; resposta 200 com `truncated=true` e 200 itens.
- **Limitação do corpus:** não havia checkout local da Editalux acessível no ambiente de implementação. A fixture sintética usa os tetos de projeção do ADR-0010 e os limites do builder, calibrada pelos agregados já registrados da Editalux (3.693 nós, 7.020 relações, 77 fluxos, 6.450 passos, 11 fluxos truncados — F2b/F2c). Reexecutar o harness contra um recorte real da Editalux continua recomendado quando o checkout estiver disponível; nenhum dado bruto do corpus é copiado.

## 2. Resultados

### Grafos (React Flow + ELK em Web Worker)

| Cenário | Iterações | Mediana | p95 | Máximo | Nós/relações no DOM |
|---|---:|---:|---:|---:|---:|
| 150 nós / 300 relações | 5 | 957,3 ms | 1091,0 ms | 1091,0 ms | 150 / 300 |
| 300 nós / 600 relações | 5 | 1542,9 ms | 1586,1 ms | 1586,1 ms | 300 / 600 |
| 400 nós / 800 relações | 5 | 1790,2 ms | 1814,9 ms | 1814,9 ms | 400 / 800 |

Os três cenários concluíram com layout e renderização completos; o teto duro de 400/800 ficou ~1,8 s na mediana. `produto.md` não fixa um alvo numérico separado para o grafo — o critério do ADR-0010 é o modo grafo sustentar o orçamento de 300 nós/600 relações, o que ocorreu sem falha de layout/render.

### Fluxo de operação

| Cenário | Iterações | Mediana | p95 | Máximo | Passos / nós / relações no DOM |
|---|---:|---:|---:|---:|---:|
| Fluxo com 256 passos (profundidade até 24) | 5 | **836,0 ms** | 842,9 ms | 842,9 ms | 256 / 256 / 255 |

O orçamento de **≤ 1 s** para fluxo renderizado foi atendido com folga (~16% abaixo do limite na mediana).

### Consulta de vizinhança

| Cenário | Medições | p50 | p95 | Máximo | Resposta |
|---|---:|---:|---:|---:|---|
| `/neighbors` com 200 folhas/400 relações, `limit=200` | 30 | 26 ms | **38 ms** | 41 ms | 200 itens, `truncated=true` |

O orçamento de **≤ 300 ms p95** foi atendido (medição local sintética; inclui HTTP + sessão + serialização).

## 3. Estratégia de layout e decisão

A primeira execução do spike usou `elk.layered.nodePlacement.strategy=NETWORK_SIMPLEX` e falhou no grafo 300/600: mediana de **11.515,7 ms** no navegador (150/300: 2.472,8 ms; 400/800: 14.575,2 ms). Isolando o layout no ELK, 300/600 levou ~18,6 s; a troca para `BRANDES_KOEPF` (estratégia default do ELK layered) reduziu o layout para ~0,8 s e o resultado completo de UI para 1,54 s, mantendo a ordem normalizada das entradas e o layout determinístico (testes de `layout.test.ts` verdes). A decisão está no [ADR-0014](../adr/0014-validacao-desempenho-visualizacao.md).

**Conclusão:** manter React Flow + ELK.js em Web Worker; **não** acionar o fallback Cytoscape. O orçamento de fluxo e o teto de 300/600 foram validados em fixture calibrada; a validação em recorte real da Editalux fica registrada como limitação até o checkout local estar disponível.

## 4. Reprodução

```bash
cd frontend
npm run test:perf
```

Saída esperada: quatro linhas `PERF_RESULT` (150/300, 300/600, 400/800 e fluxo 256) e um teste Playwright verde (o script afirma contagens de nós/relações/passos e mediana do fluxo ≤ 1000 ms; tempos de grafo são registrados para análise, não como gate).
