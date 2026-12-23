---
status: ativo
dono: observabilidade
atualizado: 2026-12-23
revisar_quando: uma fase mudar o formato de log, o mecanismo de correlação ou o health check; operação de produção entrar em F8
---

# Qualidade — Observabilidade

Dono da **linha de base de operação**: log estruturado, correlação por request id e health check. O que existe hoje: implementado em `backend/` na F0 (ver [estado.md](../estado.md)). Operação de produção — monitoramento, alertas, runbook e backup — nasce em `arquitetura/operacao.md` (F8).

## 1. Linha de base (implementada em F0)

- **Log JSON no stdout**, via `logback-spring.xml` + `logstash-logback-encoder` (campos: `timestamp`, `level`, `logger`, `thread`, `requestId`, `message`, `stack_trace`). A aplicação não grava arquivo de log: em Docker o stdout é coletado pela plataforma.
- **Request id:** `RequestIdFilter` (maior precedência) lê o header `X-Request-Id` se for válido (`[A-Za-z0-9._-]{1,64}`), senão gera um UUID; coloca em `MDC.requestId` durante a requisição, devolve no header de resposta e limpa no `finally`. Header inválido é ignorado (evita injeção em log).
- **Health:** Spring Boot Actuator expõe apenas `health` e `info`; `/actuator/health` responde com `show-details=never`. O `/actuator/health` fica fora de autenticação futuramente e fora do proxy público amplo.
- **Aplicação:** `spring.application.name=mirante`; porta configurável por `SERVER_PORT` (padrão `8080`).
- **Testes:** `HealthSmokeTest` (health 200/UP via servidor real em porta aleatória) e `RequestIdFilterTest` (eco de header válido, geração para inválido/ausente, limpeza de MDC). O log JSON é verificado no boot/smoke quando o pipeline remoto nascer (F8).

## 2. O que registrar (quando o evento existir)

- **Requisições HTTP:** request id, método, caminho **sem query string sensível**, status, duração em ms; nunca corpo, header `Authorization`, cookie ou token.
- **Análise:** eventos de ciclo de vida em `INFO` com `runId`, status, estágio, código de erro estável e `durationMs` (`runStarted`/`runFinished` em `RunExecutionService`), cancelamento solicitado (`RunCancellationService`), `failed`/`cancelled`/`succeeded` agregados; recuperação de startup loga apenas contagens de failed/cancelled/snapshots pendentes; limpeza periódica loga contagens de runs/snapshots/órfãos; kill switch de ingestão loga `WARN` sem usuário/payload. Nunca o conteúdo do código.
- **Ingestão:** origem (`zip`/`github`), tamanho, contagem de arquivos, decisão de limite/erro; URL de repositório público pode ser logada, credenciais/tokens não.
- **IA (F7):** eventos `aiExplanation`/`aiQuestion` (`INFO` com `runId`, `kind`, provedor, modelo, status, tokens, `costMicros`, duração e, em pergunta, `toolSteps`), `aiProviderFailed` (`WARN` sem payload/chave) ou `aiExplanationPersistFailed`/`aiUsageRecordFailed`/`aiQuestionFinalizeFailed` (`ERROR` com classe), sem prompt, pergunta, resposta, argumentos/saída de ferramenta ou trecho de código; decisão de cota/bloqueio retorna erro de API sem logar conteúdo.
- **Segurança:** login aceito/negado (sem token/cookie), rate limit, kill switch acionado; nunca segredo nem payload.

Use `INFO` para ciclo de vida e resultado, `WARN` para degradação recuperável (fallback, limite, regra falhou), `ERROR` para falha que exige atenção. Mensagens são eventos factuais, não prosa livre; não logar em loop por item de arquivo.

## 3. O que nunca registrar

Segredos de qualquer tipo, senhas, chaves de API, cookies, `Authorization`, strings de conexão com credenciais, conteúdo integral de arquivo do snapshot, trechos de código de repositório de usuário, prompts/respostas completos de IA, dados pessoais além do necessário. Em dúvida, não logue ou redija.

## 4. Fora do escopo agora

- **Métricas** (Micrometer/Prometheus/Grafana): sem necessidade no MVP local; entram em F8 se a operação na VPS pedir, com doc dono e sem virar requisito de produto.
- **Tracing distribuído / OpenTelemetry:** o overlay de runtime do **produto** (spans das aplicações analisadas) é funcionalidade pós-MVP, decidida em ADR próprio e armazenada como fonte separada. Não confundir com observabilidade interna da plataforma.
- **Sentry/APM externo:** só com decisão de F8 e orçamento/privacidade definidos.
- **Telemetria de frontend:** nenhuma no MVP; erros exibidos ao usuário carregam o request id para suporte.

## 5. Convenções

- Nunca incluir alta cardinalidade em nome de métrica/log estruturado (IDs de nó, nomes de arquivo, query string) como campo indexado; quando necessário para diagnóstico, vai em `details` e com retenção curta.
- Todo erro de API tem `codigo` estável de catálogo + request id na resposta; log de erro inclui `requestId` e `codigo`, sem stack trace para o cliente.
- `logback-spring.xml` e o filtro de request id são donos do formato; mudança neles atualiza este doc e os testes.
