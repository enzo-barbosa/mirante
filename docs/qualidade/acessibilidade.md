---
status: ativo
dono: acessibilidade
atualizado: 2026-12-20
revisar_quando: uma fase adicionar nova visão/componente interativo, mudar tema/contraste ou um achado de acessibilidade exigir ajuste
---

# Qualidade — Acessibilidade da SPA

Dono do contrato de **acessibilidade básica da SPA** (F4). A decisão de UX está no [ADR-0010](../adr/0010-visualizacao-e-ux.md); rotas, telas e estados em [visualizacao.md](../arquitetura/visualizacao.md); a verificação em [testes.md](testes.md); o status em [estado.md](../estado.md). O alvo é **WCAG 2.1 AA orientado** para as jornadas do MVP — não é certificação formal nem substitui teste manual com leitor de tela/zoom em F8.

## 1. Regras mínimas por área

- **Estrutura e semântica:** landmarks (`header`, `nav`, `main#conteudo`, `aside`), títulos hierárquicos (`h1` por página, `h2`/`h3` nas seções), `skip-link` "Pular para o conteúdo", links/botões nativos, `aria-current="page"` nas abas/subnav/lista de fluxos e `document.title` atualizado por rota/análise/seção (`Entrar`, `Projetos`, `Fluxos — Análise — Mirante`, etc.).
- **Teclado e foco:** todos os controles, listas, busca e diálogo são alcançáveis e operáveis por teclado; foco visível com `outline: 3px solid var(--accent)` e offset 2px; ordem de tabulação lógica; nenhuma armadilha de foco fora de diálogo modal. O grafo React Flow é complementado por listas textuais equivalentes em todas as visões (módulos/destinos/relações, grupos/entorno/funções, nós/relações da exploração e passos do fluxo), que são o caminho principal acessível; nós do grafo também são focáveis e têm `aria-label` com kind/rótulo/badge.
- **Diálogo de busca (`Ctrl/Cmd+K`):** `role="dialog"`, `aria-modal="true"`, `aria-labelledby` + `aria-describedby`, foco inicial no campo de busca, `Tab`/`Shift+Tab` presos aos controles do diálogo, `Esc`/botão/backdrop fecham e o foco retorna ao botão gatilho; resultados são botões com nome, kind, camada e qualifiedName/key em texto puro.
- **Estados dinâmicos:** carregando com `role="status"`, erros com `role="alert"` exibindo `code` + mensagem (sem stacktrace/SQL/segredo), truncamentos/avisos com `role="status"` e ação de refinar quando aplicável, barra de progresso com `role="progressbar"` e `aria-valuemin/max/now`, seleção de passo com `aria-pressed`, abas com `aria-current`.
- **Conteúdo não confiável:** nomes, chaves, qualifiedNames, metadados JSON e trechos de código são renderizados como texto React; a gaveta de evidência usa `<pre>` com texto puro, números de linha e marcador textual `▸` nas linhas do span (sem HTML/Markdown cru e sem `dangerouslySetInnerHTML`). Erros exibem apenas o envelope `code`/`message`.
- **Cor e contraste (não depender só de cor):** nó = ícone + rótulo + sublabel + borda/cor por `kind`; `unresolved` tem borda tracejada/hachura + rótulo; relação = estilo por grupo semântico + rótulo textual (`inferida`, `async`, `ciclo · retorno`); agregado mostra contagem/badge; fluxo marca `entrada`/`principal`/`ramo N`/`ciclo`. Contraste de texto normal ≥4,5:1 e foco/controles ≥3:1: paleta atual verificada — texto `#e6edf7`/superfície `#111b2e` 14,6:1, texto secundário `#9fb0c8`/superfície 7,8:1, accent `#38bdf8`/fundo `#0b1220` 8,7:1, texto primário `#00131d`/accent 8,8:1, erros/avisos/badges ≥6,2:1; campos `input`/`select` usam `--border-strong` (`#526888`) para ~3,3:1 sobre `--bg`.
- **Movimento, zoom e responsividade:** `prefers-reduced-motion: reduce` reduz animações/transições a ~0 ms; layout empilha painel lateral/canvas abaixo de 920px e reduz o canvas para 380px; chaves longas usam `overflow-wrap: anywhere`; textos de controles usam `rem` e não dependem de placeholder como label (todo campo tem `<label>`/`aria-label`).
- **Formulários e autenticação:** labels explícitos, erros globais anunciados, botões desabilitados enquanto processam; o login local aparece somente em `DEV`/teste (produção mostra apenas Google OIDC).

## 2. Evidência e limitações

- **Testes automatizados:** `SearchDialog.test.tsx` cobre abertura por atalho, foco inicial, ciclo de `Tab`/`Shift+Tab`, fechamento por `Esc` e restauração de foco; testes de `App` cobrem títulos de página, papéis/`aria-pressed`/`aria-current`, rotas profundas, estados de carregando/erro+retry/truncado e alternativas textuais; `flowModel.test.ts` cobre rótulos não dependentes só de cor (`inferida`, `async`, `ciclo`, `unresolved`); `GraphCanvas.test.tsx` cobre o canvas/worker e fallback; o Playwright E2E exercita teclado/foco do diálogo e deep link com painel/evidência em Chromium real.
- **Evidência manual:** contraste calculado sobre a paleta CSS (valores acima); revisão de landmarks, labels, foco e ordem de tabulação nas telas de login, dashboard, projeto, análise (Arquitetura/Fluxos/Achados) e busca.
- **Limitações:** não há ferramenta dedicada de auditoria automática (axe-core não foi adicionado — dependências novas exigiriam ADR; ADR-0010 cobre React Flow, ELK e Playwright); contraste/zoom/leitores de tela reais não rodam no CI e devem ser revalidados em F8; o canvas React Flow é uma representação visual complementar, não a única via de acesso aos dados.
