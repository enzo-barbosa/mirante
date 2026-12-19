# ADR-0010 — Visualização e UX do grafo

- **Status:** Aceita com ressalva (validação de desempenho do React Flow no spike de F4)
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0005](0005-persistencia-e-consulta.md) · [produto.md](../produto.md)
- **Revisar quando:** o spike de F4 não atingir o orçamento de desempenho com React Flow; grafos maiores que os limites de projeção virarem requisito; ou o desenho de navegação se mostrar confuso em teste com usuários.

## Contexto

A visualização é o coração do produto: o usuário precisa ver a arquitetura de cima, escolher um módulo/nó, expandir, e seguir o fluxo de uma operação até o banco/serviço externo, sem afogar em milhares de nós. O modelo canônico é grande (todos os tipos/funções resolvidos), o layout precisa ser compreensível e estável, e a UI precisa exibir evidência, inferência e lacunas de forma clara — além de ser acessível e testável. O autor domina React/TS; a biblioteca precisa acomodar nós customizados e grafos moderados. Nada de diff, visões salvas, exportação ou compartilhamento público no MVP.

## Decisão

- **Quatro visões derivadas do canônico**, servidas por projeções limitadas (nunca o grafo inteiro):
  1. **Visão geral** — módulos + serviços externos/tabelas como destinos agregados; arestas agregadas por tipo com contagem; card de cobertura.
  2. **Mapa do módulo** — `type`/`ui_component` agrupados por `layer`/estereótipo + endpoints, tabelas e serviços externos ao redor; relações de maior sinal; `function` só quando expandida.
  3. **Exploração** — vizinhança de um nó com expansão progressiva por tipo de relação.
  4. **Fluxo da operação** — DAG em camadas da origem (frontend ou endpoint) até sumidouros, com caminho principal, ramificações, selo `async`, tracejado para inferido/`unresolved`, ciclo/truncado e badges de achado.
- **Híbrido grafo + painel + listas:** painel lateral com metadados/evidências/vizinhos/achados do nó; listas e busca como caminho alternativo acessível e testável; o fluxo tem lista textual ordenada equivalente.
- **React Flow (`@xyflow/react`)** para o grafo e **ELK.js em Web Worker** para layout em camadas determinístico; posições nunca são persistidas no servidor. **Cytoscape.js** é fallback avaliado apenas para o modo grafo se o spike de F4 falhar o orçamento. Descartados Sigma.js/WebGL, AntV G6 e D3 custom para o MVP.
- **Limites de projeção iniciais (calibráveis):** vizinhança padrão de 150 nós / 300 arestas por resposta, com expansão incremental e teto duro (ex.: 400 nós); acima disso, a UI prioriza por tipo de relação e mostra truncamento explícito (`truncated`/`total`). O fluxo já vem limitado pelo builder.
- **Codificação visual acessível:** nó = ícone + rótulo + cor por `kind`/`layer`; agregado mostra contagem; aresta = estilo por grupo semântico, tracejada quando `inferred`, selo `async`; `unresolved` com hachura/rótulo; achados por badge. Nunca depender só de cor; filtros em grupos semânticos; foco por teclado nos controles/listas/busca.
- **Estado na URL:** projeto, análise, visão, nó, fluxo, achado e filtros são navegáveis por URL (deep link, voltar/avançar); layout e posições não.
- **Telas:** dashboard (projetos, nova análise ZIP/GitHub, quota), projeto (análises/snapshots), análise (cabeçalho + abas Arquitetura · Fluxos · Achados), busca global (Ctrl+K), gaveta de código em texto puro com span destacado. Achado tem detalhe com âncoras, evidências, premissas, verificação, recomendação, refutação e, quando habilitada, `Explanation` da IA separada.
- **Estados obrigatórios:** vazio, carregando, erro com `codigo`, truncado com caminho para refinar, processando com estágio/progresso e cancelar.
- **Fora do MVP:** diff entre versões, visões salvas, exportação/PDF, compartilhamento público, modo escuro obrigatório, minimapa/tela cheia como requisitos (podem ser polimento depois), biblioteca de code viewer pesada (gancho de evidência é `<pre>` com destaque).
- **Acompanhamento:** acessibilidade básica em `qualidade/acessibilidade.md` (F4); testes de componentes/listas com Vitest + Testing Library e jornada E2E com Playwright sobre análise semeada; spike de desempenho registrado em análise datada.

## Consequências

- A API precisa oferecer projeções e respostas com teto/truncamento; a UI nunca baixa o grafo completo.
- O layout determinístico facilita testes de snapshot visual e preserva o mapa mental do usuário entre expansões.
- React Flow entrega nós/badges customizados e foco por teclado com boa ergonomia React; se o orçamento de 300 nós/600 arestas falhar no spike, o modo grafo migra para canvas (Cytoscape) mantendo as mesmas projeções.
- O desenho híbrido (grafo + painel + listas) evita que a informação dependa de perceber um desenho complexo — importante para acessibilidade e para testes.
- A URL como estado torna cada visão compartilhável e testável por deep link; não há compartilhamento público sem autenticação.

## Alternativas descartadas

- **Grafo inteiro de uma vez ou layout por força aleatório:** complexidade visual, posições instáveis e custo de render; o usuário se perde.
- **Só listas/tabelas, sem grafo:** perde a percepção espacial que é a proposta do produto.
- **Cytoscape.js como escolha inicial:** canvas robusto, mas integração React, nós customizados e acessibilidade piores para o nosso caso de grafos limitados.
- **Sigma.js/WebGL, AntV G6, D3 custom:** escala ou controle que não precisamos, com custo de integração/estilo.
- **Persistir posições no servidor:** estado extra para invalidar a cada mudança de modelo; layout derivado resolve.
- **Renderizar Markdown/HTML de código com biblioteca pesada:** risco de XSS e peso desnecessário para o MVP; `<pre>` escapado com destaque de linhas basta.
