# ADR-0018 — Design system, temas claro/escuro e redesenho do shell

- **Status:** Aceita
- **Data:** 2026-12-23
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0010](0010-visualizacao-e-ux.md) · [visualizacao.md](../arquitetura/visualizacao.md) · [acessibilidade.md](../qualidade/acessibilidade.md) · [seguranca.md](../qualidade/seguranca.md) · [produto.md](../produto.md)
- **Revisar quando:** uma nova tela/componente visual não couber nos tokens, o tema precisar de novo modo ou persistência diferente, ou uma dependência de UI/fonte for proposta.

## Contexto

A SPA entregue em F4–F7 é funcional e testada, mas a camada visual nasceu como paleta escura única com cores hard-coded espalhadas pelo CSS e telas de login, dashboard e projeto com hierarquia básica. O feedback do owner apontou necessidade de melhoria ampla de UI/UX, e o roadmap F8 definiu **F8b** como design system com tokens, tema claro/escuro, shell, login, dashboard e projeto.

O [ADR-0010](0010-visualizacao-e-ux.md) deixou “modo escuro obrigatório” fora do MVP original; a F8 o traz para o escopo. O restante das decisões de visualização (quatro visões, React Flow/ELK, URL como estado, limites de projeção) permanece válido.

## Decisão

- **Direção visual editorial técnica:** tema claro em papel quente (`#f4f1ea`/`#fffdf8`) com texto grafite e acento azul-petróleo; tema escuro em azul-ardósia (`#0b1218`/`#111a22`) com texto claro e acento ciano. Tipografia local sem download de webfont: serifada editorial para títulos/marca, sans do sistema para UI e monoespaçada para código/rótulos técnicos. Sem biblioteca/kit de UI nem dependência nova.
- **Tokens semânticos:** `frontend/src/styles/tokens.css` define cores semânticas, tipografia, espaçamento, raios, sombras, foco, movimento e cores por `kind` do grafo para claro e escuro, com aliases legados (`--bg`, `--surface`, `--text`, `--accent`, etc.) para as telas de análise existentes. Componentes novos e ajustados usam tokens; nenhuma cor hard-coded nova.
- **Temas:** `html[data-theme="light|dark"]` seleciona o conjunto de tokens; `color-scheme` acompanha o tema. A preferência é `system` (padrão), `light` ou `dark`. Um script inline no `index.html` aplica o tema resolvido antes do primeiro render para evitar flash; o `ThemeProvider` mantém o estado, reage a mudanças de `prefers-color-scheme` quando em `system` e aplica o atributo.
- **Persistência da preferência:** apenas `localStorage['mirante.theme']` com `light`/`dark`; escolher `system` remove a chave. É preferência de UI não sensível — sessão, CSRF, tokens e qualquer dado do usuário continuam fora de storage (cookie `SESSION`/`XSRF-TOKEN`). Falha/bloqueio de storage degrada para o tema do sistema.
- **Seletor acessível:** `<select>` rotulado “Tema” com opções `Sistema`, `Claro`, `Escuro`, com ícone decorativo e rótulo visível/oculto conforme o contexto; presente no shell e na tela de login, operável por teclado.
- **Escopo visual F8b:** novo shell (header sticky, marca em SVG inline, navegação, usuário, logout, responsividade), login em duas colunas com proposta do produto e login local de desenvolvimento visualmente secundário, dashboard com quotas em cards/barras de uso, painel de novo projeto, cards de projetos e estado vazio, e projeto com breadcrumb, cards de submissão ZIP/GitHub e lista de análises com metadados. Exclusão de projeto exige diálogo de confirmação acessível (`role="dialog"`, foco inicial em Cancelar, Tab preso, Esc cancela, foco restaurado). Rotas, API, textos de erro e estados existentes são preservados; análise/grafos ficam para F8c e achados/IA/demo para F8d.
- **Acessibilidade:** tokens verificados com contraste ≥4,5:1 para texto normal e ≥3:1 para controles/foco nos dois temas; foco visível, `prefers-reduced-motion` e alternativas textuais preservados. Medições registradas em [acessibilidade.md](../qualidade/acessibilidade.md).

## Consequências

- Login, dashboard, projeto e shell ganham identidade consistente nos dois temas; as telas de análise herdam tokens/aliases sem mudança de contrato e recebem o redesenho próprio em F8c.
- O custo é um CSS de tokens + pequenos componentes (`ThemeProvider`, `ThemeToggle`, `ConfirmDialog`, `BrandMark`) e testes correspondentes; nenhuma dependência nova e nenhum risco de rede por fonte externa.
- O tema é aplicado antes do render no navegador real; em testes jsdom sem `matchMedia`, o fallback é `light`.
- Novos componentes visuais devem reutilizar tokens/aliases; cores fora da paleta exigem atualização de tokens e verificação de contraste.

## Alternativas descartadas

- **Biblioteca de componentes (MUI, Ant Design, shadcn etc.):** nova dependência, bundle e curva de adoção sem ganho para a UI atual; exigiria ADR próprio e contraria a simplicidade do SPA.
- **Manter só o tema escuro:** não atende ao escopo F8 (temas claro/escuro) nem ao feedback de UX.
- **Dois arquivos CSS ou classes por tema:** duplicação e divergência; tokens semânticos em um único lugar escalam melhor.
- **Guardar o tema em cookie/servidor:** preferência local não deve virar estado de sessão/privacidade; `localStorage` de chave única e não sensível resolve sem backend.
- **Webfont externa:** adiciona dependência de rede, latência e privacidade sem necessidade; a combinação de serifada/sans/mono locais já dá caráter editorial.
- **Diálogo nativo `<dialog>`:** suporte/estilização inconsistente e jsdom sem `showModal`; um diálogo React reutilizável com foco preso e restauração explícita é testável no gate.
