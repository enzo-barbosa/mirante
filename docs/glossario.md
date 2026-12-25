---
status: ativo
dono: glossario
atualizado: 2026-12-25
revisar_quando: um termo canônico novo nascer ou um termo mudar de nome/definição
---

# Glossário canônico — Mirante

Dono único do vocabulário. **Documentos e UI usam o termo em pt-BR; schema/API/código usam o nome em inglês; valores de enum do schema são em inglês e mapeados aqui.** Termo novo ou renomeação exige verbete neste arquivo no mesmo PR — e ADR se for estrutural. Não introduza sinônimo fora desta tabela; "não usar" lista termos proibidos em contrato e prosa normativa.

## Termos

| Termo (docs/UI) | Schema/código | Definição | Não usar |
|---|---|---|---|
| Usuário | `User` (tabela `app_user`) | Conta autenticada via Google que é dona de projetos | "cliente", "tenant" |
| Projeto | `Project` | Contêiner lógico do usuário; agrupa snapshots e análises | "repositório" como sinônimo de projeto |
| Snapshot | `Snapshot` | Retrato imutável dos arquivos analisados (hash de conteúdo + commit/ref quando GitHub) | "versão", "branch" |
| Análise | `AnalysisRun` | Execução imutável e versionada do pipeline sobre um snapshot | "rodada", "run", "job" como sinônimo de análise |
| Fila | `analysis_run` (`queued`/`running`) | Ordem persistida no PostgreSQL de análises aguardando o worker único; não é broker | "broker", "job" |
| Worker | `Worker` (subprocesso do jar do worker) | Processo isolado que lê o snapshot e emite `facts.json`, sem rede nem segredos do servidor | "executor" |
| Estágio | `stage` | Fase da análise (`ingesting`, `parsing`, `correlating`, `applying_rules`, `publishing`) | "etapa" (reservado a passo de fluxo) |
| Progresso | `progress` | Percentual 0..100 do estágio da análise | "porcentagem" |
| Cancelamento | `cancelled` (`status`) | Encerramento da análise solicitado pelo dono: imediato em `queued` e sinalizado em `running` até o worker matar o subprocesso | "abortar", "kill" |
| Quota | `app.limits` | Limites por usuário/fila/armazenamento aplicados na submissão (`ACTIVE_RUN_LIMIT_REACHED`, `QUEUE_FULL`, `STORAGE_LIMIT_REACHED`) | "cota" em contrato |
| Retenção | `app.cleanup` (`failed-run-retention`) | Prazo padrão de 24 h para remover runs `failed`/`cancelled` e seus snapshots/volume/órfãos | "TTL" em contrato |
| Modelo arquitetural | `ArchitectureModel` | Conjunto canônico de nós, relações e fluxos de uma análise, com versão de schema | "grafo" genérico |
| Módulo | `Module` (`node.kind`) | Agrupamento estrutural de nível superior derivado da estrutura do projeto (projeto Maven ou workspace frontend) | "pacote" como sinônimo de módulo |
| Monorepo | monorepo | Snapshot com múltiplos projetos Maven e/ou múltiplos workspaces frontend analisados no mesmo run (ADR-0017) | "multi-repo", "workspace" como sinônimo de snapshot |
| Workspace frontend | workspace frontend (`module:frontend:...`) | Diretório com `tsconfig.json` analisado como projeto TypeScript/React próprio dentro do snapshot; workspaces-folha são analisados isoladamente | "frontend" para qualquer subdiretório sem tsconfig |
| Design system | design tokens (`src/styles/tokens.css`) | Conjunto de tokens semânticos de cor/tipografia/espaçamento/raio/sombra que alimenta os componentes da SPA nos temas claro e escuro (ADR-0018) | "tema" como sinônimo de tokens |
| Tema | theme (`data-theme`, `localStorage['mirante.theme']`) | Aparência visual da SPA: `system` (segue `prefers-color-scheme`), `light` ou `dark`; único dado persistido localmente e não sensível | "modo escuro" como único tema suportado |
| Legenda do grafo | graph legend (`GraphLegend`, “Legenda do grafo”) | Painel textual da toolbar que explica nós (`kind`), tons de aresta, inferida tracejada, `async`, achado e `unresolved`, sem depender só de cor | usar só cor como explicação |
| Modo compacto | compact mode (densidade do grafo) | Estado padrão do grafo com mais de 40 relações em que os rótulos visuais das arestas ficam ocultos, mantendo `aria-label`, toolbar e listas textuais; pode ser alternado pelo usuário | “modo denso” como sinônimo de modo compacto |
| Demo local | local demo (`scripts/demo-local.sh`) | Roteiro reproduzível que autentica no perfil local, cria um projeto e envia o snapshot source-only do Mirante (ou `--github URL`) pelo pipeline real, acompanhando o run até o fim | “seed de produção” como sinônimo de demo local |
| Tipo | `Type` (`node.kind`) | Classe, interface, record, enum ou anotação | "classe" para o kind genérico |
| Função | `Function` (`node.kind`) | Método Java ou função TypeScript | "método" para o kind genérico |
| Componente de UI | `ui_component` (`node.kind`) | Componente React (função que retorna JSX) | "componente" isolado (ambíguo) |
| Endpoint | `Endpoint` (`node.kind`) | Operação HTTP exposta pelo backend | "rota" (reservado à rota do frontend), "URI" |
| Tabela | `Table` (`node.kind`) | Tabela do banco | "entidade" (é o `type` JPA) |
| Serviço externo | `external_service` (`node.kind`) | Sistema externo integrado (API, e-mail, pagamento, storage, governo) | "API externa" como kind |
| Não resolvido | `Unresolved` (`node.kind`) | Alvo que não foi resolvido, com motivo e dica da expressão original | "desconhecido", "erro" |
| Nó | `Node` | Unidade do grafo com `kind`, `key`, atributos, derivação e evidência | "elemento", "objeto", "vértice" |
| Relação | `Edge` | Vínculo direcionado e semanticamente tipado entre dois nós | "aresta", "conexão", "link" |
| Ponto de entrada | `Entrypoint` (atributo/capacidade) | Nó que pode iniciar fluxo: endpoint ou origem de chamada HTTP no frontend | "entrada" genérica |
| Fluxo | `Flow` | Subgrafo derivado em DAG que representa o caminho de uma operação a partir de um ponto de entrada | "trilha", "jornada"; "caminho" é uma sequência dentro do fluxo |
| Passo do fluxo | `FlowStep` | Nó alcançado em um fluxo, com aresta de entrada, profundidade e ramo | "etapa" |
| Achado | `Finding` | Observação produzida por regra determinística versionada, com categoria, confiança, âncoras, evidência e verificação | "alerta", "insight", "problema"; "recomendação" é campo |
| Recomendação | `recommendation` (campo do achado) | Ação, benefício esperado e riscos sugeridos por uma regra | usar como sinônimo de achado |
| Explicação | `Explanation` | Texto gerado por IA, ancorado em evidências de uma análise; não é fato nem achado | "resposta" como contrato, "análise" |
| Fatos para regras | `ruleFacts` | Bloco aditivo opcional de `facts v0` emitido pelo worker Java (laços, call sites, associações JPA, acessos, queries de repositório e config allowlist) para as regras determinísticas; são fatos de entrada, não achados | "fatos de performance", "achados no worker" |
| Evidência | `Evidence` | Referência verificável a um local do snapshot (arquivo + span) e ao produtor que a gerou | "prova", "fonte" |
| Trecho | `Snippet` | Texto extraído do snapshot delimitado por um span de evidência | "código" genérico |
| Citação | `Citation` | Referência que a IA faz a uma evidência existente na resposta | usar para Evidência |
| Derivação | `derivation` | Como um nó/relação foi obtido (ver tabela de valores abaixo) | "origem", "tipo" |
| Confiança | `confidence` | Grau qualitativo da detecção estática (`high`/`medium`/`low`); separado de categoria e impacto | confundir com impacto ou categoria |
| Heurística | `Heuristic` | Correlação inferida versionada (`id` + versão), ex.: vínculo de URL | "regra" |
| Regra | `Rule` | Detector determinístico e versionado de achados (`ruleId`, `ruleVersion`, `rulesetVersion`) | "heurística" |
| Diagnóstico | `Diagnostic` | Registro de limite da análise (arquivo ignorado, parse falhou, regra falhou, alvo não resolvido) com código | "erro" (reservado a falha de execução) |
| Cobertura | `Coverage` | Métricas calculadas de uma análise (arquivos, endpoints, chamadas resolvidas, vínculos, entidades, unresolved) | número digitado à mão |
| Camada | `layer` (atributo) | Papel arquitetural derivado do nó (ex.: controller, service, repository, ui) | "camada" como tipo de nó |
| Componente | — (sem kind) | Palavra ambígua: em contrato use `ui_component`, `type` ou `function` conforme o caso | usar em contrato/schema |

## Valores canônicos de enum

| Conceito | Valor no schema | Termo em docs/UI |
|---|---|---|
| Derivação (nó/relação) | `direct` | constatado (sintaxe/configuração lida diretamente) |
| Derivação (nó/relação) | `resolved` | resolvido (resolução semântica de símbolo/tipo) |
| Derivação (nó/relação) | `inferred` | inferido (correlação heuristicamente versionada) |
| Derivação (nó/relação) | `observed_runtime` | observado em runtime (overlay futuro; não produzido no MVP) |
| Confiança | `high` / `medium` / `low` | alta / média / baixa (`low` não emite achado) |
| Categoria de achado | `structural_fact` | fato estrutural |
| Categoria de achado | `risk_pattern` | padrão de risco |
| Categoria de achado | `opportunity` | oportunidade |
| Categoria de achado | `hypothesis` | hipótese (reservada ao runtime; não emitida no MVP) |
| Severidade de diagnóstico | `info` / `warning` / `error` | informativo / aviso / erro (do diagnóstico, não da análise) |
| Escopo de fluxo | `backend` / `e2e` | fluxo backend / fluxo ponta a ponta |

Kinds de nó, kinds de relação, campos e regras (ex.: `PERF-001`) são definidos no [modelo arquitetural](arquitetura/modelo-arquitetural.md), no schema em `contracts/schemas/model/v0/` e no doc de regras; este glossário é dono apenas do nome canônico e da tradução.
