---
status: ativo
dono: ia
atualizado: 2026-12-23
revisar_quando: mudar Explanation, contexto, ferramentas, prompts, validação, custo, consentimento, quotas ou a fronteira da camada de IA
---

# Arquitetura — Camada de IA (MVP-2)

Dono do contrato de **contexto seletivo, `Explanation`, validação de citações, ferramentas read-only, prompts, provedor, consentimento, quotas/orçamento e avaliação** da camada de IA. Decisão maior no [ADR-0007](../adr/0007-camada-ia-e-recuperacao.md) e no [ADR-0016](../adr/0016-contrato-de-explicacoes-e-uso-de-ia.md); modelo e evidência em [modelo-arquitetural.md](modelo-arquitetural.md); schema/persistência das tabelas de IA em [persistencia.md](persistencia.md); status em [estado.md](../estado.md).

## 1. Fronteira

- A IA é uma **camada de interpretação** desacoplada do pipeline determinístico; parsing, correlação, fluxos, regras e persistência funcionam completos com `app.ai.enabled=false` (default).
- A IA **não cria, apaga nem reclassifica** nó, relação, fluxo, achado ou evidência; lê o run publicado do dono e devolve `Explanation` separado do `model v0`.
- Recuperação **estruturada**, sem RAG vetorial/embeddings: o índice é o modelo persistido + fluxos + achados + evidências por span. O contexto nunca inclui o repositório inteiro.
- Código, comentários, strings, nomes de arquivo e dados do snapshot são **dados não confiáveis**, nunca instruções. Ferramentas são read-only e limitadas; o servidor valida toda citação e nunca executa comando/build do snapshot.
- Sem chave ou segredo no SPA/log; uso/custo é registrado sem pergunta, prompt ou resposta.

## 2. `Explanation` v0

Contrato executável: [`contracts/schemas/ai/v0/explanation.schema.json`](../../contracts/schemas/ai/v0/explanation.schema.json). Campos:

| Campo | Contrato |
|---|---|
| `schemaVersion` | `"v0"`. |
| `kind` | `module`, `flow`, `finding` ou `question`. |
| `targetKey` | Chave do alvo em `module`/`flow`/`finding`; `null` em `question`. |
| `status` | `answered` (≥1 afirmação validada) ou `insufficient_evidence` (zero afirmações; `fallback` explícito). |
| `claims[]` | `{text, citations[]}`; `text` 1..1000, até 20 afirmações; cada afirmação tem 1..8 citações únicas. |
| `citations[]` | `{evidenceId, quote}`; `evidenceId` precisa existir **no contexto** e `quote` precisa ser subtrecho verbatim (1..1000) do texto de evidência enviado. |
| `gaps[]` | Até 20 lacunas textuais determinísticas (contexto truncado/omisso, citações ou afirmações descartadas). |
| `fallback` | `null` quando `answered`; `"não há evidência na análise"` quando `insufficient_evidence`. |
| `model` | `{provider, modelId}` efetivamente usados (nunca chave/base URL). |
| `promptVersion` | Versão do prompt/contrato de saída (inicial `v1`). |
| `contextManifest` | Manifesto determinístico do contexto (`runId`, `kind`, `targetKey`, `contextVersion="1"`, listas de chaves incluídas, `evidenceIds`, `estimatedTokens`, `tokenBudget`, `truncated`, `redactions`, `omittedEvidence`). |

**Regras de validação no servidor:**

1. A resposta do provedor deve ser JSON estrito no formato `{"claims":[{"text","citations":[{"evidenceId","quote"}]}]}`; campo ausente, tipo errado, limite excedido ou JSON malformado é falha de provedor (`AI_PROVIDER_FAILED`), não `Explanation` parcial.
2. Citação inválida (ID ausente do `contextManifest.evidenceIds`, evidência não presente no contexto, `quote` vazio ou que não seja substring exata do texto da evidência após normalização de quebra de linha) é descartada. Se a afirmação ficar sem citação válida, ela é descartada; os descartes entram em `gaps` com contagem genérica, sem ecoar texto inválido.
3. Citações duplicadas são deduplicadas preservando a primeira ordem. Lacunas do contexto (truncamento/omissões) são propagadas para `gaps`.
4. Sem afirmação válida: `status=insufficient_evidence`, `claims=[]`, `fallback="não há evidência na análise"`; nunca se inventa afirmação de preenchimento.
5. A saída é exibida como texto puro; a UI não renderiza HTML/Markdown vindo do modelo.

## 3. Contexto seletivo e manifesto

O builder lê o run `succeeded` do dono via consultas somente leitura, aplica limites e produz também o texto/estrutura enviada ao provedor.

- **Seleção por alvo:** `module` inclui o nó do módulo, tipos/componentes e entorno do módulo, relações entre visíveis e achados ancorados em seus nós/arestas; `flow` inclui o fluxo, seus passos (até o limite), nós/arestas dos passos e achados ancorados no fluxo/passos; `finding` inclui o achado e nós/arestas/fluxos âncora; `question` começa com módulos, destinos, achados resumidos e usa ferramentas para detalhar.
- **Evidências:** apenas evidências referenciadas pelos itens selecionados, lidas pelo `EvidenceSnippetService` (caminho canônico sob `app.storage.root`/snapshot, arquivo regular ≤1 MiB, UTF-8 estrito, span + 2 linhas de contexto até 40 linhas). Evidência sem fonte disponível é omitida e contabilizada.
- **Allowlist e redaction:** tipos de evidência `code`, `config`, `migration`, `manifest`; caminhos sensíveis (`.env*`, `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`, `*.keystore`, `id_rsa*`, `id_ed25519*`, `.npmrc`, `.pypirc`, caminhos com `secret`/`credential` em nome de arquivo) são omitidos; linhas com segredo (`password`/`secret`/`token`/`api_key`/`authorization`/credenciais em URL/Bearer/chaves privadas) têm o valor substituído por `[REDACTADO]`; metadados, atributos e textos/inputs de achados passam pela mesma redaction. O texto redigido é o texto autorizado para citação.
- **Limites iniciais:** orçamento default `8000` tokens (estimativa conservadora: `ceil(bytes UTF-8 / 3)`), `contextVersion="1"`, até 40 nós, 60 arestas, 10 fluxos/60 passos, 20 achados, 12 evidências e 4000 caracteres por evidência. Ordem de prioridade: resumo do alvo, demais metadados em ordem determinística de chave, depois evidências em ordem de `evidenceId`; o que não couber é omitido e marca `truncated=true`. O manifesto lista chaves ordenadas e `estimatedTokens <= tokenBudget`.
- **Sem vazamento:** o contexto não inclui variáveis de ambiente, `.env`, segredos de configuração, prompt/resposta de outra interação nem conteúdo fora do snapshot do run.

## 4. Ferramentas read-only

Disponíveis em **perguntas livres** (`POST /questions`); explicações de alvo (`POST /explanations`) continuam single-shot e cacheadas. Sempre no escopo do run do dono, com argumentos JSON estritos (objeto ≤4096 caracteres, campos desconhecidos rejeitados), limite de saída e no máximo **4 execuções de ferramenta** por interação. Argumento/ferramenta inválida vira resultado de erro limitado (`{"error":{"code","message"}}`) para o modelo e conta passo, sem efeito colateral.

| Ferramenta | Entrada | Saída/limites |
|---|---|---|
| `get_node` | `key` ≤512 | Nó + metadados redigidos + evidências resumidas (id/path/sourceType/span, sem texto para citar). |
| `neighbors` | `key`, `direction in/out/both` (default `both`), `kind` do enum de relações, `limit 1..50` (default 20) | Vizinhos e arestas com atributos redigidos e evidências resumidas. |
| `get_flow` | `key` ≤512 | Fluxo + passos (até 60) e resumos de nós/arestas; atributos redigidos. |
| `get_finding` | `key` ≤512 | Achado redigido + evidências resumidas. |
| `read_span` | `evidenceId` ≤128, `contextLines 0..5` (default 2), `maxLines 1..40` (default 40) | **Único** caminho para trazer texto novo de evidência: `EvidenceSnippetService` com allowlist/redaction, teto de 40 linhas/4000 caracteres; caminho sensível/ausente retorna `EVIDENCE_NOT_FOUND` sem ler. |
| `search_symbol` | `query 1..200`, `limit 1..20` (default 10) | Busca lexical no modelo; saída truncada explicitamente. |

Loop e contexto:

- Cada resposta do provedor pode trazer `content` **ou** `tool_calls`. `tool_calls` são processados na ordem; até 4 execuções contam passo (chamadas extras na mesma resposta recebem `TOOL_STEP_LIMIT` sem executar). Depois de 4 passos, a próxima chamada ao provedor é feita com `tools` omitido e mensagem final explícita; se ainda vier `tool_calls`, é `AI_PROVIDER_FAILED`.
- Deadline de **45 s total** compartilhado por chamadas, ferramentas e espera; o timeout de cada chamada HTTP é o tempo restante.
- Ferramentas nunca escrevem, não leem arquivos arbitrários, não acessam rede e não saem do run. Saída de ferramenta é dado não confiável e é serializada em mensagem `tool` com `tool_call_id`.
- O custo estimado de cada saída de ferramenta (JSON serializado) consome o `context-token-budget` restante; se não couber, a saída é substituída pelo erro `TOOL_BUDGET_EXCEEDED` e o truncamento/omissão fica explícito em `gaps`/manifesto.
- O contexto efetivo da pergunta acumula o contexto inicial + chaves/evidências descobertas; `contextManifest` final tem `kind=question`, `targetKey=null`, listas ordenadas/únicas e `evidenceIds` **somente** de evidências cujo texto foi realmente enviado (contexto inicial ou `read_span`). O validador aceita `quote` verbatim de qualquer trecho enviado para o mesmo `evidenceId`.

## 5. Provedor, prompts e configuração

- Cliente **OpenAI-compatible** (`POST <base-url>/chat/completions`) por configuração de ambiente; sem SDK/framework de agentes. Modelo inicial viável: DeepSeek V4.1 Flash 1214, sempre como configuração, nunca hardcoded.
- Propriedades `app.ai` (todas validadas na inicialização; `validate()` em `AiProperties`/`AiConfigurationCheck`):
  - `enabled` (default `false`), `base-url`, `model`, `api-key` (somente ambiente), `provider-name` (default `openai-compatible`), `timeout` (default `45s`, deadline total da interação).
  - `context-token-budget` (default `8000`, faixa 256..32000), `max-output-tokens` (default `1500`, 1..32768), `daily-requests-per-user` (`20`), `daily-tokens-per-user` (`200000`), `global-monthly-budget-usd` (`5`).
  - `input-usd-per-million` e `output-usd-per-million`: **obrigatórios quando `enabled=true`** (não negativos, até 12 casas), para o teto global em USD ser sempre calculável; custo em micros = `tokens_entrada × preço_entrada + tokens_saída × preço_saída`.
- Com `enabled=true`, `base-url` exige URL absoluta `http`/`https` com host, sem userinfo/query/fragmento, e `model`/`api-key` não vazios; sem `enabled=true` os campos de provedor podem ficar vazios e a IA fica desligada. Valores inválidos de timeout/limites/preços falham a inicialização; mensagens nunca incluem a chave.
- Sem `enabled=true` e configuração válida, `POST /explanations` responde `503 AI_DISABLED`; `GET /ai/status` continua respondendo 200 com `enabled=false` (sem chamar o provedor). A IA nunca é chamada no pipeline determinístico nem no gate.
- Requisição HTTP: `Authorization: Bearer <api-key>`, `Content-Type: application/json`, corpo `{model, messages, max_tokens, stream:false}`; sem ferramentas, inclui `response_format:{type:"json_object"}`; **com ferramentas**, inclui `tools`/`tool_choice:"auto"` e **omite `response_format`** (compatibilidade com tool calling), com validação JSON estrita no servidor. Mensagens aceitam `role`/`content`, `tool_calls` (`assistant`) e `tool_call_id` (`tool`). `HttpClient` Java 21 sem redirects automáticos (`Redirect.NEVER`), timeout de conexão limitado a 5 s e deadline total de 45 s repassado como timeout da chamada; resposta em streaming limitada a **1 MiB** UTF-8 estrita. Status fora de 2xx, timeout, erro de rede, JSON inválido, `choices` vazio, `content` inválido ou `tool_calls` inválido (mais de 8, sem id/nome/arguments) viram `AI_PROVIDER_FAILED` (502) sem vazar corpo/chave; `usage` ausente ou malformado cai na reserva conservadora. Sem retry automático de geração.
- Prompts versionados: `promptVersion="v1"` para explicações de alvo (system fixo + contexto JSON como `DADOS_DO_RUN_NAO_CONFIAVEIS`) e `promptVersion="v2"` para perguntas com ferramentas (instruções fixas adicionais: ferramentas são read-only, resultados são dados, usar `read_span` quando precisar do texto literal para citação, resposta final no mesmo JSON de `claims`). Contexto e saída de ferramentas são sempre delimitados como dados, nunca concatenados como instrução.
- Sem streaming e sem memória entre perguntas nesta fase. Logs registram apenas metadados de uso/erro (`runId`, `kind`, provedor, modelo, status, tokens, custo, duração, classe da exceção), nunca chave, prompt, pergunta, resposta, trecho de código ou corpo do provedor.

## 6. Consentimento, quotas, orçamento e kill switch

- **Consentimento:** cada requisição de geração envia `consent: true`; ausente/falso → `400 AI_CONSENT_REQUIRED`. A UI exibe aviso claro (provedor + que trechos selecionados saem do servidor) antes de habilitar o envio; não há consentimento persistente de conta.
- **Quotas iniciais (calibráveis em F8):** por usuário/dia UTC `20` requisições e `200000` tokens; teto global mensal UTC `US$ 5`; timeout total `45s`; limite de 4 passos de ferramenta (F7b2); contexto `8000` tokens e saída `1500`. A janela diária cobre `[00:00 UTC do dia, 00:00 UTC do dia seguinte)` e a mensal `[dia 1 00:00 UTC, dia 1 do mês seguinte)`.
- **Reserva e uso:** uma linha `ai_usage` por interação (nunca por chamada interna de ferramenta), com status `reserved → succeeded | failed`. Antes de chamar o provedor, em transação com `pg_advisory_xact_lock` exclusivo de uso de IA, o servidor soma requisições/tokens do usuário no dia e custo global no mês, verificando limites, e insere a reserva com tokens estimados do prompt (conservador: 3 bytes UTF-8/token + instruções) mais `max-output-tokens` e custo correspondente. Em perguntas com ferramentas, cada chamada adicional ao provedor é reservada incrementalmente na mesma linha antes da chamada (revalidando tokens/teto sob o lock) e, após cada resposta, a reserva daquela chamada é substituída pelo `usage` real (ou mantida se o provedor omitir `usage`); falha no meio do loop mantém a reserva da chamada falha e finaliza a linha como `failed`. Cache hit de explicação de alvo não chama o provedor, não cria linha de uso e não consome quota; `question` nunca é cacheada.
- **Erros estáveis:** `AI_DISABLED` (503), `AI_CONSENT_REQUIRED` (400), `AI_QUOTA_EXCEEDED` (429), `AI_BUDGET_EXCEEDED` (429), `AI_PROVIDER_FAILED` (502), `INVALID_PARAMETER` (400), `RUN_NOT_FOUND`/`NODE_NOT_FOUND`/`MODULE_NOT_FOUND`/`FLOW_NOT_FOUND`/`FINDING_NOT_FOUND` (404), `RUN_NOT_SUCCEEDED` (409); erros de ferramenta (`TOOL_NOT_FOUND`, `INVALID_ARGUMENT`, `TOOL_STEP_LIMIT`, `TOOL_BUDGET_EXCEEDED`, `NODE_NOT_FOUND`, `FLOW_NOT_FOUND`, `FINDING_NOT_FOUND`, `EVIDENCE_NOT_FOUND`, `TOOL_FAILED`) voltam como resultado estruturado ao modelo, não como HTTP; empacotados no envelope `{"error":{"code","message"}}` sem segredo, prompt, stacktrace ou fonte. Em `POST /explanations` a ordem é: autenticação/CSRF (filtro) → ownership (404) → validação do corpo (400) → `app.ai.enabled` (503) → consentimento (400) → run `succeeded` (409) → cache → alvo/contexto (404) → reserva/quota (429) → provedor/validação (502); alvo inexistente não consome quota. Em `POST /questions`: autenticação/CSRF → ownership (404) → validação da pergunta 1..2000 (400) → `app.ai.enabled` (503) → consentimento (400) → run `succeeded` (409) → contexto inicial → reserva/quota (429) → loop/provedor/validação (502).
- **Fallback de cota:** `insufficient_evidence` não é erro (é `Explanation` válido e pode ser cacheado); falha do provedor nunca persiste explicação parcial nem expõe payload do provedor.

## 7. Persistência, cache e API

- A migração [`V5__ai_layer.sql`](../../backend/src/main/resources/db/migration/V5__ai_layer.sql) cria `ai_explanation` (cache de explicações por run/alvo/modelo/prompt/versão de contexto, sem `question`) e `ai_usage` (uso/custo sem conteúdo); colunas, checks, índices e cascatas estão em [persistencia.md](persistencia.md). `ai_usage.run_id` vira `NULL` após exclusão do run e o cache cai em cascata com o run.
- **Cache:** `module`/`flow`/`finding` reutilizam `Explanation` com mesmo `(runId, kind, targetKey, provider, modelId, promptVersion, contextVersion)`; fallback de validação também é cacheado com a mesma chave; `question` nunca é cacheada nem guardada. Cache hit não cria linha de uso e é resolvido antes de contexto/quota/provedor.
- **Rotas (owner-only, run `succeeded`, CSRF em mutações):**
  - `POST /api/runs/{runId}/explanations` — body `{"kind":"module"|"flow"|"finding","targetKey":"...","consent":true}` → 200 `Explanation` (cache ou geração).
  - `GET /api/runs/{runId}/ai/status` — `{enabled, providerName, consentRequired, dailyRequestsUsed, dailyRequestsLimit, dailyTokensUsed, dailyTokensLimit, globalBudgetExhausted}`; não chama o provedor e retorna 200 mesmo com `enabled=false` (após ownership/run `succeeded`).
  - `POST /api/runs/{runId}/questions` — body `{"question":"...","consent":true}` → 200 `Explanation` (`kind=question`, `targetKey=null`, `promptVersion="v2"`, sem cache/histórico; ferramentas read-only; uma linha `ai_usage` com `request_kind=question`).
  - Erros/ordem: ver §6; run ausente/terceiro → `404 RUN_NOT_FOUND`; run do dono não publicado → `409 RUN_NOT_SUCCEEDED`; UUID/body inválidos → `400 INVALID_PARAMETER`; IA desligada → `503 AI_DISABLED`; provedor/validação estrutural → `502 AI_PROVIDER_FAILED`.

## 8. Avaliação e testes

- **Gate local/CI (sem LLM/rede externa):** testes de schema `Explanation`, contexto/manifesto determinístico, seleção/truncamento, allowlist/redaction, validação de citações (ID inexistente, fora do contexto, quote não verbatim, duplicada), fallback, prompt injection em comentários/strings do snapshot e fixture/golden sintético; integração com run persistido (PostgreSQL real).
- **F7b1:** testes do cliente HTTP com `HttpServer` local (payload/headers/usage/limite 1 MiB/sem redirect/timeout/UTF-8), validação de `app.ai`, quotas/orçamento com Testcontainers (janela diária/mensal, concorrência, cache hit sem uso, cascata/`run_id NULL`), API real (`RANDOM_PORT`) com provedor fake injetado, consentimento/kill switch/ownership/CSRF e logs sem chave/prompt/resposta/trecho.
- **F7b2:** ferramentas read-only (positivas/negativas, limites, redaction, `read_span` seguro, injeção tratada como dado), cliente com `tools`/`tool_calls`/mensagens `tool`, loop com fake provider (resposta final, citação validada, múltiplas chamadas, teto de 4 execuções e chamada final sem ferramentas, tool call tardio → 502, falha do provedor), pergunta sem cache nem histórico, quota incremental por chamada e logs sem pergunta/resposta/tool output/chave.
- **F7c:** UI `/runs/:runId/ai` (status/uso, consentimento por envio, explicação de alvo e pergunta livre, citações na `EvidenceDrawer`, fallback/gaps/manifesto em texto puro, deep link sem POST), testada com API mockada em Vitest/Playwright, sem LLM/rede.
- **Conjunto-ouro sintético (F7d):** `backend/src/test/resources/fixtures/ai/gold-set.json` (`version=1`, `rule-facts-demo-v1`) com 5 casos sobre o run sintético `rule-facts-demo`: explicação de módulo, fluxo e achado (`selector=first`) e 2 perguntas livres, cada um com `expectedStatus=answered` e caminhos de evidência esperados. `AiGoldSetTest` (parse/validação/gaps/quote/paths) e `AiGoldSetIntegrationTest` (alinhamento ao run persistido, resposta simulada mista com citação inválida/afirmação descartada, métricas e relatório somente com metadados) rodam no gate sem rede/LLM. O conjunto-ouro específico da Editalux será adicionado quando o corpus estiver acessível.
- **Avaliação real opt-in (F7d):** harness separado do gate/CI em `AiEvaluationHarnessTest`, marcado com tag JUnit `ai-eval` e excluído do Surefire padrão; profile Maven `ai-eval` + `MIRANTE_AI_EVAL=1 ./scripts/eval-ai.sh` (exige `APP_AI_ENABLED=true`, `APP_AI_BASE_URL`, `APP_AI_MODEL`, `APP_AI_API_KEY`, preços de input/output e worker Java). Usa PostgreSQL/Testcontainers, seed sintético `rule-facts-demo` com o snapshot real da fixture e chama a API HTTP (`POST /explanations`, `POST /questions`) contra o provedor OpenAI-compatible configurado, com wrapper de teste registrando as respostas brutas. Métricas por caso e agregadas: provedor/modelo, `promptVersion`, status, tokens/custo (`ai_usage`), duração, citações retornadas válidas (revalidação independente contra contexto/evidências), citações inválidas descartadas e afirmações descartadas (gaps), afirmações sem citação, `evidenceId` inexistente, acerto de evidência esperada, chamadas ao provedor/passos de ferramenta. Relatório somente com metadados em `backend/target/ai-eval/report.json` (override `MIRANTE_AI_EVAL_OUTPUT`), sem prompt, pergunta, resposta, trecho/código ou chave; exit code não zero em violação de contrato, erro de provedor, falha de status esperado ou erro de execução. O script e o profile não são chamados pelo gate/CI; a execução real com modelo/Editalux depende de chave e corpus disponíveis e mantém a ressalva registrada em [estado.md](../estado.md).
- **Metas de cobertura:** `com.mirante.ai` entra no JaCoCo com ≥60% de linhas junto do primeiro módulo; backend global ≥70% mantido.
