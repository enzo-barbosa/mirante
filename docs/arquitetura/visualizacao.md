---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar rotas/URL, telas, projeções visuais, codificação do grafo, estados de UI, autenticação da SPA ou orçamento de renderização
---

# Arquitetura — Visualização e UX

Dono do contrato de **informação, rotas/URL, telas, componentes, projeções visuais, estados e interação da SPA** (F4). A decisão e alternativas estão no [ADR-0010](../adr/0010-visualizacao-e-ux.md); os dados/consultas em [persistencia.md](persistencia.md) e [plataforma.md](plataforma.md); a segurança em [seguranca.md](../qualidade/seguranca.md) (acessibilidade básica nasce em F4c); o status em [estado.md](../estado.md).

## 1. Fronteira

- **SPA React/TS/Vite** servida na mesma origem da API em produção; em desenvolvimento o Vite faz proxy de `/api`. O frontend não calcula o modelo canônico nem recebe o grafo inteiro: consome projeções limitadas da API e renderiza dados como texto/estrutura escapada, nunca HTML de repositório.
- **Sem estado de sessão em storage:** a sessão vive no cookie `SESSION` (`HttpOnly`) e o CSRF no cookie legível `XSRF-TOKEN` → header `X-XSRF-TOKEN` em mutações. Nada de tokens em `localStorage`/`sessionStorage`.
- **Quatro visões do modelo (ADR-0010):** visão geral, mapa do módulo, exploração progressiva e fluxo da operação; mais busca global, painel de nó e gaveta de evidência. Achados reais dependem de F6; até lá a aba mostra estado vazio e não inventa achados/badges.
- **Fora do MVP:** diff entre versões, visões salvas, exportação/PDF, compartilhamento público, code viewer pesado e persistir posições no servidor.

## 2. Rotas e URL como estado

| Rota | Tela/contrato |
|---|---|
| `/login` | Login Google (e login local apenas em dev/teste). Autenticado redireciona para `/`. |
| `/` | Dashboard: quotas atuais, projetos, criação e exclusão. Exige sessão. |
| `/projects/:projectId` | Projeto: análises/snapshots, submissão ZIP/GitHub. Exige sessão e ownership (API responde 404 para terceiro). |
| `/runs/:runId` ou `/runs/:runId/architecture` | Análise, aba Arquitetura (padrão). Exige sessão/ownership. |
| `/runs/:runId/flows` | Análise, aba Fluxos. |
| `/runs/:runId/findings` | Análise, aba Achados (estado vazio até F6). |
| rota desconhecida | Estado 404 com retorno ao dashboard. |

- **Navegação:** History API + `URLSearchParams` (sem biblioteca de roteamento); back/forward e deep links funcionam e são recarregáveis. Rotas desconhecidas não quebram a SPA.
- **Parâmetros de visão (F4b/F4c):** seleção de módulo, nó, fluxo, evidência, busca e filtros são codificados na query string (valores com `/`, `:` e `#` sempre URL-encoded) e restaurados no carregamento; posições de layout nunca vão para a URL nem para o servidor.

## 3. Autenticação, sessão e CSRF na SPA

- **Boot:** `GET /api/auth/me`; `401 UNAUTHENTICATED` → `/login`; erro inesperado mostra envelope de erro com `code`. Qualquer `401` subsequente limpa o usuário e volta ao login.
- **Login Google:** botão/link para `/oauth2/authorization/google` (fluxo OIDC do backend).
- **Login local:** formulário exibido somente quando `import.meta.env.DEV`/teste (não existe no build de produção); envia `POST /api/auth/local-login` e chama `GET /api/auth/me` para obter o usuário e emitir o cookie CSRF.
- **Mutações:** o cliente lê `XSRF-TOKEN` e envia `X-XSRF-TOKEN` em `POST`/`PUT`/`PATCH`/`DELETE`; envia `credentials: same-origin`; multipart (`file`) não define `Content-Type` manualmente.
- **Logout:** `POST /api/auth/logout` com CSRF; volta ao login.
- **Erros:** envelope `{"error":{"code","message"}}` vira estado/alerta com mensagem pt-BR e `code` visível; nunca exibe stacktrace/caminho/segredo.

## 4. Telas e estados (F4a)

- **Dashboard (`/`):** carrega `GET /api/projects` e `GET /api/account/limits`; mostra quotas (análises ativas/limite, fila global/limite, armazenamento usado/limite, projetos/limite), lista ordenada de projetos com link e exclusão (`DELETE /api/projects/{id}`) e criação (`POST /api/projects {"name"}`); estados vazio/carregando/erro com retry e erro de ação (ex.: `PROJECT_LIMIT_REACHED`).
- **Projeto (`/projects/:projectId`):** carrega `GET /api/projects/{projectId}` (404 de terceiro tratado como erro); lista runs/snapshots com origem, status, estágio, progresso, erro e timestamps; formulários de submissão:
  - ZIP: `POST /api/projects/{projectId}/snapshots/zip` multipart `file` → 202 `{snapshotId, runId, status}` → navega para o run;
  - GitHub: `POST /api/projects/{projectId}/snapshots/github` `{"url"}` → 202 → navega para o run.
  - Erros de limites/kill switch/validação/inatividade são exibidos com o código estável (ex.: `ACTIVE_RUN_LIMIT_REACHED`, `QUEUE_FULL`, `STORAGE_LIMIT_REACHED`, `INGESTION_DISABLED`, `ZIP_TOO_LARGE`, `INVALID_GITHUB_URL`).
- **Análise (`/runs/:runId/:section`):** carrega `GET /api/runs/{runId}/status` e continua polling enquanto `queued`/`running` (parada em terminais ou unmount); exibe badge de status, estágio, barra de progresso acessível (`role="progressbar"`), erro estruturado e timestamps; oferece **Cancelar análise** (`POST /api/runs/{runId}/cancel`) enquanto ativo, com estado de cancelamento solicitado/terminal; abas Arquitetura/Fluxos/Achados navegáveis por URL. Em F4a as abas mostram estados informativos; as visões chegam em F4b/F4c e achados em F6.
- **Estados obrigatórios em todas as telas:** vazio, carregando (`role="status"`), erro com `code` + retry, truncado com ação para refinar (F4b/F4c) e processando com estágio/progresso/cancelamento.

## 5. Visões do modelo (contrato F4b/F4c)

- **Visão geral:** módulos + destinos agregados (tabelas e serviços externos) + arestas agregadas por tipo/contagem + card de cobertura; projeção vem de `/api/runs/{runId}/overview` estendida (campos atuais preservados).
- **Mapa do módulo:** projeção limitada por módulo agrupando `type`/`ui_component` por `layer`/estereótipo, com endpoints/tabelas/serviços externos ao redor e relações de maior sinal; `function` só aparece ao expandir; projeção dedicada da API.
- **Exploração progressiva:** usa `/neighbors` com `key`, `direction`, `kind` e `limit`, expandindo sob demanda; limites iniciais do ADR-0010 (150 nós/300 arestas por resposta e teto duro ~400) com `truncated` e ação de refinar. A UI nunca baixa o grafo completo.
- **Fluxo da operação:** `/flows` + `/flows/detail`; DAG em camadas com caminho principal (`isPrimary`), ramificações (`parentStepKey`/`branchIndex`), `async`, `inferred` tracejado, `unresolved`, ciclos e `truncated`; lista textual ordenada equivalente sempre disponível.
- **Painel de nó e gaveta de evidência:** `/node?key=` para metadados/evidências e `/evidence/{id}/snippet` para texto puro em `<pre>` (destaque do span, sem HTML/Markdown cru); truncado explícito quando o trecho for cortado.
- **Busca global (`Ctrl+K`):** `/search?q=` com `limit`/`truncated`; resultados navegam ao nó no contexto da visão.
- **Codificação visual acessível:** nó = ícone + rótulo + cor por `kind`/`layer`; agregado mostra contagem; aresta = estilo por grupo semântico + tracejado para `inferred` + selo `async`; `unresolved` com rótulo/hachura; achados (quando F6 existir) por badge — nunca depender só de cor.
- **Layout:** React Flow (`@xyflow/react`) + ELK.js em Web Worker; determinístico para o mesmo modelo/versão; posições nunca persistidas. Cytoscape só como fallback se o spike de F4c falhar o orçamento (ADR novo antes).

## 6. Testes e evidências

- **F4a:** Vitest + Testing Library com `fetch` mockado para cliente API (CSRF/erros/204/401), roteador/URL/back-forward, formatadores e jornada de componentes (login, dashboard/projetos/quotas, projeto/ZIP/GitHub, run failed/cancelamento/abas/404/logout); backend cobre os endpoints de apoio em `PlatformIntegrationTest`. Números e cobertura em [estado.md](../estado.md).
- **F4b/F4c:** testes de projeções/limites no backend, componentes das visões, acessibilidade básica e jornada Playwright sobre fixture semeada (API mockada no job frontend), além do spike de desempenho datado.
