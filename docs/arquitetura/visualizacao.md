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
| `/runs/:runId` ou `/runs/:runId/architecture` | Análise, aba Arquitetura (padrão) com subvisões por query string. Exige sessão/ownership. |
| `/runs/:runId/flows` | Análise, aba Fluxos (DAG/lista em F4c; placeholder informativo). |
| `/runs/:runId/findings` | Análise, aba Achados (estado vazio até F6). |
| rota desconhecida | Estado 404 com retorno ao dashboard. |

- **Navegação:** History API + `URLSearchParams` (sem biblioteca de roteamento); back/forward e deep links funcionam e são recarregáveis. Rotas desconhecidas não quebram a SPA.
- **Query da aba Arquitetura:** `view=overview|module|explore` (padrão `overview`), `module=<moduleKey>` (mapa do módulo; ausente mostra seletor), `expand=<typeKey>` (expande funções do tipo/`ui_component` no mapa do módulo), `node=<nodeKey>` (abre o painel do nó e, em `explore`, seleciona o nó/foco inicial), `evidence=<evidenceId>` (abre a gaveta de evidência), `direction=both|out|in` (padrão `both`), `kind=<edgeKind>` (opcional), `limit=1..200` (padrão 50). Chaves com `/`, `:` e `#` são sempre URL-encoded; valores padrão são omitidos; parâmetros inválidos caem no padrão da view; posições de layout nunca vão para a URL nem para o servidor.
- **Subvisões:** links preservam `node`/`evidence` para manter painel/gaveta ao alternar de visão; ao trocar filtros de exploração (`direction`/`kind`/`limit`), o grafo acumulado é reiniciado para o foco atual. A visão selecionada usa `aria-current="page"`.

## 3. Autenticação, sessão e CSRF na SPA

- **Boot:** `GET /api/auth/me`; `401 UNAUTHENTICATED` → `/login`; erro inesperado mostra envelope de erro com `code`. Qualquer `401` subsequente limpa o usuário e volta ao login.
- **Login Google:** botão/link para `/oauth2/authorization/google` (fluxo OIDC do backend).
- **Login local:** formulário exibido somente quando `import.meta.env.DEV`/teste (não existe no build de produção); envia `POST /api/auth/local-login` e chama `GET /api/auth/me` para obter o usuário e emitir o cookie CSRF.
- **Mutações:** o cliente lê `XSRF-TOKEN` e envia `X-XSRF-TOKEN` em `POST`/`PUT`/`PATCH`/`DELETE`; envia `credentials: same-origin`; multipart (`file`) não define `Content-Type` manualmente; requisições de leitura aceitam `AbortSignal` para cancelar ao trocar de tela/filtro.
- **Logout:** `POST /api/auth/logout` com CSRF; volta ao login.
- **Erros:** envelope `{"error":{"code","message"}}` vira estado/alerta com mensagem pt-BR e `code` visível; nunca exibe stacktrace/caminho/segredo.

## 4. Telas e estados (F4a/F4b)

- **Dashboard (`/`):** carrega `GET /api/projects` e `GET /api/account/limits`; mostra quotas (análises ativas/limite, fila global/limite, armazenamento usado/limite, projetos/limite), lista ordenada de projetos com link e exclusão (`DELETE /api/projects/{id}`) e criação (`POST /api/projects {"name"}`); estados vazio/carregando/erro com retry e erro de ação (ex.: `PROJECT_LIMIT_REACHED`).
- **Projeto (`/projects/:projectId`):** carrega `GET /api/projects/{projectId}` (404 de terceiro tratado como erro); lista runs/snapshots com origem, status, estágio, progresso, erro e timestamps; formulários de submissão:
  - ZIP: `POST /api/projects/{projectId}/snapshots/zip` multipart `file` → 202 `{snapshotId, runId, status}` → navega para o run;
  - GitHub: `POST /api/projects/{projectId}/snapshots/github` `{"url"}` → 202 → navega para o run.
  - Erros de limites/kill switch/validação/inatividade são exibidos com o código estável (ex.: `ACTIVE_RUN_LIMIT_REACHED`, `QUEUE_FULL`, `STORAGE_LIMIT_REACHED`, `INGESTION_DISABLED`, `ZIP_TOO_LARGE`, `INVALID_GITHUB_URL`).
- **Análise (`/runs/:runId/:section`):** carrega `GET /api/runs/{runId}/status` e continua polling enquanto `queued`/`running` (parada em terminais ou unmount); exibe badge de status, estágio, barra de progresso acessível (`role="progressbar"`), erro estruturado e timestamps; oferece **Cancelar análise** (`POST /api/runs/{runId}/cancel`) enquanto ativo, com estado de cancelamento solicitado/terminal; abas Arquitetura/Fluxos/Achados navegáveis por URL. Em run `succeeded`, o cabeçalho oferece a **busca global**; em run não publicado a aba Arquitetura informa que a visão aguarda a conclusão.
- **Arquitetura (`/runs/:runId/architecture`):** subvisões `Visão geral`, `Mapa do módulo` e `Exploração` com painel de nó e gaveta de evidência laterais; cada subvisão trata vazio, carregando (`role="status"`), erro com `code` + retry e truncamento com ação de refinar. A API de consulta exige run `succeeded`.
- **Busca global (botão no cabeçalho da análise ou `Ctrl/Cmd+K`, fecha com `Esc`):** diálogo acessível com campo e envio; `GET /api/runs/{runId}/search?q=<termo>&limit=10`; valida 2..100 caracteres, mostra carregando/erro/retry, vazio, resultados truncados (`truncated`/`limit`) e lista em texto. Selecionar módulo navega para `view=module&module=<key>`; selecionar outro nó navega para `view=explore&node=<key>` (preservando filtros de exploração quando já estava em `explore`) e fecha o diálogo.

## 5. Visões do modelo (F4b)

- **Visão geral:** consome `GET /api/runs/{runId}` (card de cobertura com métricas destacadas e detalhes das restantes) e `GET /api/runs/{runId}/overview` (campos atuais preservados + `destinations`, `destinationsTruncated`, `aggregatedEdges`, `aggregatedEdgesTruncated`; contrato/limites em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d)). Grafo: nós = módulos + destinos; relações = agregadas por `kind` com contagem (`×N`); clique em módulo abre o mapa do módulo; clique em destino abre o painel do nó. Listas textuais de módulos, destinos e relações agregadas são o caminho alternativo acessível; truncamentos (200 destinos/500 relações) aparecem com orientação para refinar/buscar.
- **Mapa do módulo:** consome `GET /api/runs/{runId}/module-map?key=&expand=&limit=` (contrato em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d)). Sem `module`, mostra seletor com `GET /overview`. Com módulo: `groups[]` por `layer`/`stereotype` (cards com contagem, nós e ação **Expandir/Recolher funções**), `surrounding[]` (endpoints, tabelas, serviços externos), `expandedFunctions` (funções do tipo expandido) e `edges[]` (relações de maior sinal entre nós visíveis). O grafo mostra grupos + entorno + funções expandidas; o seletor **Limite da projeção** (25/50/100/200) refina todas as listas; `truncated`/flags de truncamento exibem aviso com **Aumentar limite** enquanto houver próximo passo (até 200). `MODULE_NOT_FOUND`/`NODE_NOT_FOUND` viram erro com código e retry.
- **Exploração progressiva:** consome `GET /api/runs/{runId}/node?key=` (foco/inicial) e `GET /api/runs/{runId}/neighbors?key=&direction=&kind=&limit=`. Controles: direção (`both`/`out`/`in`), tipo de relação (todos ou `EdgeKind` do modelo) e limite por consulta (25/50/100/150/200; padrão 50). O carregamento inicial traz o nó foco + sua vizinhança; selecionar um nó já presente preserva o grafo acumulado (o painel abre o detalhe), enquanto **Expandir vizinhança** em cada nó busca `/neighbors` e acumula nós/relações sem duplicar. Orçamento da UI: inicial **150 nós / 300 relações**; ao atingir, aviso com **Ampliar orçamento** eleva ao teto duro **400 nós / 800 relações**; acima disso, aviso para refinar filtros/trocar foco. Resposta com `truncated=true` mostra aviso e **Aumentar limite** (próximo passo até 200) ou orientação para refinar por direção/tipo. Trocar filtro reinicia o grafo para o foco selecionado; trocar para nó fora do grafo inicia novo foco. A UI nunca baixa o grafo inteiro.
- **Painel do nó e gaveta de evidência:** `node=<key>` abre painel lateral (`GET /node?key=`) com kind, key, qualifiedName, linguagem, camada, módulo/pai, derivação, confiança, metadados JSON em `<pre>` texto puro e lista de evidências (`Ver trecho` → `evidence=<id>`), além de **Explorar vizinhança** fora de `explore`. `evidence=<id>` abre gaveta lateral com `GET /evidence/{id}/snippet` (padrão `contextLines=3`, `maxLines=80`): path/span, `<pre>` com linhas como texto puro, número de linha, marcador textual `▸` e destaque não dependente só de cor nas linhas do span, e aviso explícito quando `truncated=true`. Sem HTML/Markdown cru; erros de snippet (`EVIDENCE_NOT_FOUND`, `EVIDENCE_SOURCE_NOT_FOUND`) exibem código + retry.
- **Busca global:** ver §4; resultado são botões com nome, kind, camada e qualifiedName/key em texto puro; `limit=10` e aviso de truncamento.
- **Codificação visual acessível:** nó = ícone + rótulo + sublabel + borda/cor por `kind`; `unresolved` tem borda tracejada/hachura e rótulo; agregado mostra contagem/badge; relação = estilo por grupo semântico (`data`, `call`, `external`, `structure`) + tracejado e sufixo textual `inferida` quando `inferred` + `async` no rótulo/lista; nunca depender só de cor; listas textuais equivalentes em todas as visões (caminho por teclado).
- **Layout determinístico:** React Flow (`@xyflow/react`) + ELK.js (`elkjs`, algoritmo `layered`, direção `DOWN`, `considerModelOrder`/`NETWORK_SIMPLEX`) executado em Web Worker (`layout.worker.ts`); entrada normalizada (nós/relações ordenados por id, duplicados/auto-relações/relações inválidas removidos) para o mesmo modelo/versão produzir as mesmas posições. Se o Worker não existir/falhar, fallback local em camadas determinístico; posições nunca são persistidas. O canvas tem altura fixa (460px; 380px em telas menores) e lista textual alternativa. Cytoscape fica como fallback apenas se o spike de F4c falhar o orçamento (ADR novo antes).
- **Fora da F4b:** fluxo DAG/lista textual, acessibilidade formal/Playwright e spike de desempenho (F4c); achados reais/badges (F6).

## 6. Testes e evidências

- **F4a:** cliente API (CSRF/erros/204/401), roteador/URL/back-forward, formatadores e jornada de login/dashboard/projetos/ZIP/GitHub/run/cancelamento/abas/404/logout.
- **F4b:** backend cobre `/overview` estendido e `/module-map` em `ApiIntegrationTest` e auth/ownership/`RUN_NOT_SUCCEEDED` em `PlatformIntegrationTest`; frontend tem testes de cliente API (query/sinal/abort), `architectureQuery`, layout determinístico (fallback + ELK), `GraphCanvas` (worker/fallback), acumulação/limites de exploração e jornada de UI (visão geral/cobertura, mapa/grupos/expansão, painel/evidência em texto puro, exploração/filtros/truncamento, busca `Ctrl+K`, erro+retry). Números e cobertura em [estado.md](../estado.md).
- **F4c:** fluxo DAG/lista, acessibilidade básica, jornada Playwright sobre fixture semeada (API mockada no job frontend) e análise datada do spike de desempenho.
