---
status: ativo
dono: processo
atualizado: 2026-12-20
revisar_quando: uma retrospectiva de fase apontar falha do processo, ou uma decisão de fluxo mudar
---

# Processo — Mirante

Único dono de **como o trabalho é feito**: git, PR, commits, Issues, WIP, CI/GitHub Actions, proteção da `main`, DoD, ADRs, revisão e retrospectiva. Regras de produto, contrato e arquitetura não moram aqui. O comportamento esperado de agentes de IA está em [agentes.md](agentes.md).

## 1. Git e fluxo de trabalho

- **`main` é a linha sempre verde e publicável.** Nada entra sem o gate local e o CI verdes.
- **`main` protegida por ruleset ativo (F0.1):** PR obrigatório (sem aprovações obrigatórias — projeto solo), 8 checks obrigatórios, branch atualizada, sem force-push/delete e sem bypass; merge apenas por merge commit. Detalhes em § 5 · CI e proteção da `main`.
- **Branch curta por tarefa**, criada a partir da `main` atualizada; nunca se trabalha direto na `main` (exceção única: o commit de bootstrap de um repositório ainda vazio).
- **1 PR = 1 tarefa = 1 issue.** O PR é aberto mesmo em projeto solo: é o que dá revisão estruturada, histórico e evidência para o portfólio.
- **Merge por merge commit** (preserva os commits atômicos da branch); branch apagada depois do merge. Sem `force-push` em histórico já publicado.
- **Working tree limpo ao encerrar uma unidade de trabalho:** pendência ou vira commit/PR, ou vira issue.

## 2. Commits atômicos e contínuos

- **Commitar ao concluir cada unidade lógica**, não no fim do dia nem em lote. Um commit tem um único motivo e deixa a árvore compreensível.
- **Conventional Commits em inglês, verbo imperativo, sem ponto final:** `feat(rules): add perf-001 query-in-loop rule`, `docs(adr): record model v0`, `fix(ingestao): reject zip symlinks`.
- Commits de correção de revisão podem ser incorporados com `fixup`/`rebase` no próprio branch antes do merge; o que foi publicado na `main` não se reescreve.

## 3. Issues, milestones e WIP

- **Backlog no GitHub Issues**, agrupado em **Milestones por fase do roadmap** (F0…F8). Tarefa em andamento ou concluída referencia a issue (`Closes #N`).
- **Issue = pacote de tarefa:** objetivo, escopo dentro/fora, "Ler antes", decisões/contratos aplicáveis, critérios de aceite, plano de teste/comandos, docs a atualizar, riscos e pontos de parada. Sem isso a tarefa ainda não está pronta (ver [agentes.md](agentes.md) § Pacote de tarefa).
- **Checkbox em issue/PR é definição ou aceite, não progresso.** Progresso mora no estado da issue e em [estado.md](estado.md); métricas (testes, cobertura) vêm de automação, nunca digitadas.
- **WIP = 1:** uma tarefa avança por vez; a próxima só começa quando a anterior estiver mergeada com a `main` verde. Tarefa grande demais vira fatias menores antes de começar.
- **Fatia vertical:** a entrega deixa a árvore verde, testada e coerente (código + teste + doc dono + estado no mesmo PR). Sem código órfão, placeholder ou `TODO` sem issue.
- **Ao remover algo, remover na mesma entrega** (código, teste, contrato, doc, estado).

## 4. Spikes

- Spike é uma investigação **com pergunta definida e tempo limitado** (normalmente 1–2 dias). Produz um registro datado em `docs/analises/` e, se for o caso, um ADR; **o código do spike é descartado**.
- Código de spike só entra em produção se for reimplementado com testes, contrato e revisão — e aí segue o fluxo normal.

## 5. Qualidade e Definition of Done

O gate tem duas pontas com os mesmos checks: o **local** (`./scripts/gate-local.sh`, que orquestra `scripts/check-contracts.sh`, `node scripts/check-docs.mjs`, `scripts/check-worker-java.sh`, `scripts/check-worker-ts.sh` — `npm ci` condicional, build, testes/cobertura nativa ≥75% e smoke determinístico do CLI em fixture —, `scripts/check-backend.sh` e `scripts/check-frontend.sh`; o backend usa Testcontainers PostgreSQL 17, exige Docker daemon, o fat jar do worker Java e o CLI do worker TS já construídos — por isso os workers rodam antes do backend; o frontend roda lint, Vitest, build e E2E Playwright/Chromium, exigindo o Chromium instalado uma vez via `cd frontend && npx playwright install chromium`) e o **remoto** (`.github/workflows/ci.yml`). Execute o gate local antes de abrir/atualizar o PR; a **saída real** e o resultado do CI vão no corpo do PR.

### CI e proteção da `main`

- **CI público no GitHub Actions** (`.github/workflows/ci.yml`), disparado por `push` na `main`, `pull_request` e `workflow_dispatch`. Sem `paths-ignore`: com minutos gratuitos em repositório público, PR de docs roda igual e nenhum check obrigatório falta.
- **Jobs paralelos:** `contracts` (JSON Schema + `docker compose config`), `docs` (frontmatter + links relativos), `backend` (Java 21 Temurin, cache Maven em `backend/pom.xml` e `workers/java/pom.xml`, setup Node 24 via `.nvmrc` com cache npm em `workers/ts/package-lock.json`; `./scripts/check-worker-java.sh` com verify/JaCoCo e smoke do fat jar, `./scripts/check-worker-ts.sh` com build/testes/cobertura nativa e smoke do CLI **antes** de `./scripts/check-backend.sh` com Testcontainers PostgreSQL 17/JaCoCo, pois os testes da fila executam o jar real do worker), `frontend` (Node 24 via `.nvmrc`, cache npm em `frontend/package-lock.json`, `npm ci`, `npx playwright install --with-deps chromium`, `./scripts/check-frontend.sh` com lint, Vitest, build e E2E Playwright com API mockada). Os jobs chamam os mesmos scripts `check-*` do gate local.
- **Higiene de workflow:** `permissions: contents: read`; `concurrency` por workflow/ref cancela execução antiga; `timeout-minutes` por job; checkout sem credenciais persistidas; actions pinadas por **commit SHA** com versão no comentário (Dependabot atualiza); nenhum segredo nos workflows atuais.
- **Varreduras de segurança:** `gitleaks.yml` varre o histórico completo em todo push/PR (`--redact --exit-code 1`; binário 8.30.1 verificado por SHA-256); `trivy.yml` procura vulnerabilidades CRITICAL/HIGH (ignore-unfixed) em `backend`, `workers/java`, `workers/ts` e `frontend` + misconfig, semanalmente e em push/PR; `codeql.yml` analisa `java-kotlin` (build manual em `backend/` e `workers/java/`) e `javascript-typescript` em push/PR/semana — gratuito em repositório público. Todos com `permissions` mínimas, `concurrency`, timeout e actions pinadas por SHA.
- **Dependabot:** atualização semanal (Maven em `/backend` e `/workers/java`, npm em `/frontend` e `/workers/ts`, GitHub Actions em `/`), agrupada em minor/patch, sem auto-merge; PR do Dependabot passa pelo CI normal e pela revisão do dono. **Todos os majors do npm em `/frontend` ficam ignorados** (`dependency-name: "*"`, `version-update:semver-major`) até uma tarefa de upgrade coordenado pós-MVP — ex.: plugin-react 6 exige Vite 8 (ADR-0002) e ESLint 10 conflita com o ecossistema atual de plugins; minors/patch continuam e o `ignore` sai nessa tarefa.
- **Proteção da `main` (F0.1c):** ruleset ativo na branch padrão — PR obrigatório (0 aprovações obrigatórias; projeto solo não aprova o próprio PR), checks obrigatórios `contracts`, `docs`, `backend`, `frontend`, `gitleaks`, `trivy-fs`, `codeql-java` e `codeql-js`, branch atualizada antes do merge (`strict`), sem force-push nem delete, **sem bypass**, merge apenas por merge commit. PR de fork também passa pelos checks; workflow de fork só roda após aprovação.
- **Postura do Actions:** `GITHUB_TOKEN` com permissão padrão read-only, Actions não cria nem aprova PRs, aprovação obrigatória para workflows de todos os colaboradores externos/forks, `delete_branch_on_merge` ligado; nenhum segredo nos workflows atuais.
- **Publicidade e forks:** repositório público ⇒ PRs de forks rodam com token somente leitura e sem segredos; nada de `pull_request_target` executando código do PR com segredos; aprovação para workflows de colaboradores externos é configurada em F0.1c.

Um item está pronto (DoD) quando:

- [ ] o gate local está verde (saída no PR) e o CI do PR está verde nos checks obrigatórios;
- [ ] há teste de regressão para bug ou teste/fixtures para comportamento novo (positivos e negativos quando for regra/analisador);
- [ ] o contrato novo/alterado está no doc dono, no mesmo PR;
- [ ] `docs/estado.md` foi atualizado se o status/limitação mudou;
- [ ] `docs/glossario.md` foi atualizado se surgiu termo canônico;
- [ ] há ADR novo se a mudança tocou stack, arquitetura, schema/modelo, regra, segurança ou outro tema estrutural (ADR-0011);
- [ ] não há segredo versionado nem log de sessão/execução de IA;
- [ ] os critérios de aceite da issue foram atendidos e o escopo não foi ampliado nem reduzido em silêncio;
- [ ] a issue foi fechada pelo PR.

Checagens que máquina consegue fazer entram no gate **junto do primeiro artefato que verificam**; não criamos automação de documentação antes de existir documento/fato para checar.

## 6. Revisão e merge

- **Merge é ato exclusivo do dono do repositório.** Agente de IA ou automação nunca executa merge de PR, fecha/reabre PR ou dispara re-run de workflow sem pedido explícito do dono para aquele PR. Confirmar plano ou receber “pode começar” autoriza implementar e abrir o PR — não mergear. Exceção: instrução explícita do dono para o PR específico (ex.: “pode mergear #N”), com gate local e checks obrigatórios verdes.
- O PR preenche o template: o que mudou, delta de docs, evidências, checklist DoD, lacunas/riscos.
- O autor revisa o próprio diff antes de abrir; quem aprova é o dono do repositório. Mudança fora do escopo é devolvida como issue, não corrigida de carona.
- Em mudança de maior risco (modelo, regra, segurança, IA), é recomendada uma revisão de contexto limpo contra os docs donos/ADRs antes do merge (o autor não é o único leitor).
- Merge só com gate local e checks obrigatórios do CI verdes; depois do merge, `main` é atualizada e o branch é apagado.

## 7. ADRs

- Decisão estrutural vira arquivo curto em `docs/adr/` (`NNNN-titulo-em-kebab-case.md`): **Contexto · Decisão · Consequências · Alternativas descartadas**, com status, data, decisores, relacionados e `revisar_quando`.
- **Status:** `Proposta`, `Aceita`, `Aceita com ressalva`, `Substituída por ADR-XXXX`.
- **Decisão nova → ADR novo.** Decisão superada → o ADR novo marca o antigo como substituído; os dois ficam no histórico. **ADR aceito não é reescrito** para refletir o presente.
- O racional e as alternativas moram no ADR — não no índice, no roadmap nem no README. O índice/roadmap só apontam.
- Exigem ADR: stack, fronteiras de módulo, modelo/evidência, persistência, regra de desempenho, contrato de IA, segurança/limites, escolha de biblioteca estrutural. Não exigem: ajuste visual, texto de cópia, refatoração interna sem mudança de contrato.

## 8. Documentação e histórico

- **Docs primeiro para contratos:** DTO, erro, coluna, evento, schema, regra e flag vivem no doc dono e mudam no mesmo PR do código. Lacuna de fato já decidido → corrija o doc no mesmo PR; lacuna que exige decisão nova → pare e proponha ADR/pergunta ([agentes.md](agentes.md)).
- Estrutura, dono de cada fato, limites de tamanho e regras de documentação pertencem a [docs/README.md](README.md).
- **Sem log de sessão de IA e sem changelog manual.** Para "o que mudou": `git log`/PRs; para "por que foi decidido": ADR; para "o que existe hoje": `estado.md`; para "o que vem": roadmap/issues.
- Segredos: `.env` local ignorado; `.env.example` versionado apenas com placeholders ([seguranca.md](qualidade/seguranca.md)).

## 9. Retrospectiva leve

Ao fechar cada fase, revisar evidências de processo — retrabalho, defeitos escapados, vezes em que o agente leu o doc errado, tempo de revisão, regras que atrapalharam. Se algo mudar, a decisão vira PR neste arquivo (e registro datado em `docs/analises/` quando ajudar a explicar o porquê). Regra sem dor real que a justifique não entra; regra que não ajuda sai.
