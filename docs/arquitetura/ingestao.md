---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar fontes, upload/staging, extração segura, limites, diagnósticos de ingestão, ciclo de vida do snapshot, cancelamento/recuperação, quotas/kill switch/retenção ou o acionamento pelo worker
---

# Arquitetura — Ingestão de snapshots

Dono do contrato de **ingestão de fontes não confiáveis**: upload/staging, download GitHub, extração manual segura, limites, diagnósticos, erros e ciclo de vida do snapshot. A decisão está em [ADR-0009](../adr/0009-ingestao-e-codigo-nao-confiavel.md), os limites em [ADR-0008](../adr/0008-contas-fila-e-limites.md) e os códigos em [ADR-0013](../adr/0013-codigos-de-erro-da-api-em-ingles.md). Schema/volume em [persistencia.md](persistencia.md); autenticação/ownership/fila/worker/cancelamento/recuperação/quotas/kill switch/retenção em [plataforma.md](plataforma.md); status em [estado.md](../estado.md). **F3b cobre ZIP, F3c cobre GitHub público, F3d aciona a ingestão pelo worker, F3e-1 cobre cancelamento/recuperação e F3e-2 cobre quotas de submissão, kill switch e retenção/limpeza.**

## 1. Fronteira

- **Fonte não confiável, nunca executada:** ZIP e tarball são dados; não há build, script, hook, `git clone`, `unzip`/`tar` de sistema, recursão em arquivos internos nem leitura fora do workspace. Nenhum trecho de código é copiado para banco/modelo; o snapshot contém apenas arquivos relativos.
- **ZIP (F3b):** upload autenticado com staging limitado; `Snapshot pending` + `AnalysisRun queued`; `SnapshotIngestionService.ingest(snapshotId, runId)` extrai para `snapshots/<snapshotId>` (`ready`/`failed`) e registra diagnósticos.
- **GitHub público (F3c):** URL estrita; `Snapshot pending` + `AnalysisRun queued` sem rede na API; `GitHubIngestionService.ingest(snapshotId, runId)` resolve commit pela API, baixa tarball oficial em streaming com allowlist/redirects/timeouts, extrai `.tar.gz` seguro e publica `ready`/`failed` com hash/refs/diagnósticos.
- **Execução assíncrona (F3d/F3e-1):** a API só registra `pending/queued`; o worker único reivindica o run e, no estágio `ingesting`, chama `SnapshotIngestionService`/`GitHubIngestionService` conforme `source_type` quando o snapshot está `pending` ([plataforma.md §6](plataforma.md#6-fila-worker-e-execução-f3d)). Snapshot `ready` é aceito sem reingestão; falha de ingestão marca o snapshot `failed` e o run `failed` com o mesmo código estável; o worker Java só roda com snapshot `ready`. Cancelamento do run não desfaz um snapshot já pronto e não apaga snapshot/staging na hora (a retenção de 24 h da F3e-2 remove runs `failed`/`cancelled` e seus snapshots/arquivos); cancelamento de run em `running` é checado antes/depois da ingestão e durante o worker. Recuperação de startup marca snapshot ainda `pending` de run `running` interrompido como `failed` e limpa staging/extração/diretório parcial ([plataforma.md §6.5](plataforma.md#65-heartbeat-e-recuperação-após-crash-f3e-1)). Extração ZIP/GitHub continua provada diretamente nos testes de ingestão e ponta a ponta nos testes da fila/ciclo de vida.
- **Quotas, kill switch e retenção (F3e-2):** submissões ZIP/GitHub checam `app.ingestion.enabled` (503 `INGESTION_DISABLED` após ownership), run ativo do dono (409 `ACTIVE_RUN_LIMIT_REACHED`), fila global (429 `QUEUE_FULL`) e armazenamento (409 `STORAGE_LIMIT_REACHED`) em transação serializada por advisory lock ([plataforma.md §6.7](plataforma.md#67-quotas-armazenamento-e-kill-switch-f3e-2)); a retenção de 24 h remove runs `failed`/`cancelled` e seus snapshots/staging/volume sem outros runs e varre órfãos ([plataforma.md §6.8](plataforma.md#68-retenção-limpeza-e-órfãos-f3e-2)). Runs já aceitos drenam mesmo com a ingestão desligada.
- **Fora da F3:** UI (F4), worker TS/React (F5), regras (F6), IA (F7) e deploy (F8); GitHub privado/token.

## 2. Submissão ZIP

`POST /api/projects/{projectId}/snapshots/zip` (`multipart/form-data`, parte `file`):

| Situação | Resposta |
|---|---|
| Sessão ausente | 401 `UNAUTHENTICATED` |
| CSRF ausente/inválido | 403 `CSRF_INVALID` |
| Projeto ausente ou de terceiro | 404 `PROJECT_NOT_FOUND` (ownership antes do staging e com lock `FOR KEY SHARE` na transação) |
| Parte `file` ausente ou arquivo vazio | 400 `INVALID_PARAMETER` |
| Upload comprimido > 10 MiB | 413 `ZIP_TOO_LARGE` (borda `spring.servlet.multipart` + contagem durante streaming) |
| Ingestão desligada / quotas | 503 `INGESTION_DISABLED`; 409 `ACTIVE_RUN_LIMIT_REACHED`/`STORAGE_LIMIT_REACHED`; 429 `QUEUE_FULL` ([plataforma.md §6.7](plataforma.md#67-quotas-armazenamento-e-kill-switch-f3e-2)) |
| Sucesso | **202** `{"snapshotId","runId","status":"queued"}` |

- **Streaming/staging:** blocos para `tmp/ingest/<snapshotId>.zip` (nome derivado do UUID), SHA-256 incremental, teto 10 MiB; temporário removido em falha. `content_hash` = SHA-256 do ZIP; `content_ref = "zip:<sha256>"`; `source_ref` = nome base sanitizado (sem diretório/controle, ≤120 chars, fallback `upload.zip`).
- **Registro atômico e limites:** ownership (404) → kill switch (503) → validação do arquivo (400/413) → staging → transação com lock do projeto e checagem de quota serializada (run ativo/fila/armazenamento); nela cria `Snapshot` (`source_type=zip`, `status=pending`, `root_path=snapshots/<snapshotId>`) + `AnalysisRun` (`queued`, `stage=queued`, `progress=0`); falha de banco/quota remove o staging.

## 3. Submissão GitHub

`POST /api/projects/{projectId}/snapshots/github` (`application/json`, `{"url":"https://github.com/<owner>/<repo>[/tree/<ref>]"}`):

| Situação | Resposta |
|---|---|
| Sessão ausente / CSRF inválido / projeto de terceiro | 401 `UNAUTHENTICATED` / 403 `CSRF_INVALID` / 404 `PROJECT_NOT_FOUND` |
| JSON malformado/ausente | 400 `INVALID_PARAMETER` |
| URL ausente/inválida | 400 `INVALID_GITHUB_URL` |
| Ingestão desligada / quotas | 503 `INGESTION_DISABLED`; 409 `ACTIVE_RUN_LIMIT_REACHED`/`STORAGE_LIMIT_REACHED`; 429 `QUEUE_FULL` ([plataforma.md §6.7](plataforma.md#67-quotas-armazenamento-e-kill-switch-f3e-2)) |
| Sucesso | **202** `{"snapshotId","runId","status":"queued"}` (sem chamada de rede) |

- **URL estrita:** somente `https://github.com/<owner>/<repo>` ou `.../tree/<ref>`; rejeita HTTP, userinfo, porta, query, fragmento, `%`, `\`, espaços/controle, barras extras, `..`, host parecido/outro host e limites de tamanho (owner ≤39, repo ≤100, ref ≤200). `<ref>` pode conter `/` em segmentos válidos (`feature/x`). URL canônica é usada em `source_ref`/`content_ref` no pending.
- **Registro:** ownership (404) → kill switch (503) → URL estrita → transação com lock do projeto e quota (run ativo/fila/armazenamento) cria `Snapshot` (`source_type=github`, `source_ref`/`content_ref` = URL canônica, `content_hash=NULL`, `status=pending`, `root_path=snapshots/<snapshotId>`) + `AnalysisRun` (`queued`, `stage=queued`, `progress=0`); `V3__github_ingestion.sql` torna `content_hash` nullable. A resolução de repositório/ref é assíncrona: URL sintaticamente válida gera 202; repo privado/inexistente/ref inválida falha na ingestão como `REPOSITORY_NOT_FOUND`.
- **Resolução de commit:** `GET https://api.github.com/repos/{owner}/{repo}/commits?sha=<ref>&per_page=1` (ou `?per_page=1` para branch default), extrai o primeiro `sha` (`^[0-9a-f]{40}$`). Sem token/credenciais do usuário; headers `Accept: application/vnd.github+json` e `User-Agent: mirante`.
- **Download:** `GET https://codeload.github.com/{owner}/{repo}/tar.gz/<sha>` em streaming para `tmp/ingest/<snapshotId>.tar.gz` com SHA-256 incremental e teto **20 MiB** (`max-tarball-bytes`), sem confiar em `Content-Length`; excesso → `TARBALL_TOO_LARGE`.

### 3.1 Transporte, allowlist e SSRF

- **`GitHubTransport`** é a fronteira de transporte; em produção `JdkGitHubTransport` usa Java 21 `HttpClient` nativo (sem dependência nova), com `redirects=NEVER`, timeouts configuráveis em `app.ingestion.github` (`connect-timeout=5s`, `request-timeout=30s`) e máximo de redirects `3`. Testes usam transporte falso; nenhuma chamada GitHub real no gate.
- **Allowlist:** somente HTTPS nos hosts `github.com`, `api.github.com`, `codeload.github.com`, sem userinfo/porta/fragmento; todo redirecionamento 3xx tem `Location` resolvido e revalidado (incluindo relativos/protocol-relative) antes de seguir. Redirect para outro host/HTTP/porta/credenciais ou excesso de saltos → `GITHUB_REDIRECT_INVALID`; o corpo da resposta é fechado em todos os caminhos.
- **Respostas:** metadados limitados a 1 MiB e parseados como JSON array; `404`/`409`/`401`/`403` sem rate limit → `REPOSITORY_NOT_FOUND`; `403` com `X-RateLimit-Remaining: 0`, `429`, `5xx`, timeout/falha de rede/JSON inválido → `GITHUB_REQUEST_FAILED`; corpo vazio ou `sha` inválido → `GITHUB_REQUEST_FAILED`.
- **Sem segredo:** nenhum `Authorization`/token GitHub é enviado nesta fase; erros/logs não incluem URL com credenciais, cabeçalhos ou conteúdo.

## 4. Extração segura

### 4.1 ZIP (`SnapshotIngestionService` + `ZipArchiveExtractor`)

`ingest(snapshotId, runId)` exige snapshot `pending`, run `queued` do snapshot e staging regular ≤10 MiB; extrai com Apache Commons Compress (`ZipFile`) para `tmp/ingest/<snapshotId>.extract`, promove atomicamente para `snapshots/<snapshotId>` e atualiza `Snapshot.status=ready` + diagnósticos na mesma transação. Falha → `failed`, remove ZIP/extração/snapshot parcial e lança `IngestionException`; o worker F3d marca o run `failed` com o mesmo código.

### 4.2 Tarball GitHub (`GitHubIngestionService` + `TarGzArchiveExtractor`)

- Resolve commit, baixa para `tmp/ingest/<snapshotId>.tar.gz`, extrai com `GzipCompressorInputStream` + `TarArchiveInputStream` (Commons Compress) para `tmp/ingest/<snapshotId>.extract` e promove atomicamente para `snapshots/<snapshotId>`.
- **Prefixo GitHub:** todo tarball deve ter um único primeiro segmento `<repo>-<sha>/`; ele é removido e qualquer entrada fora dele ou com arquivo na raiz → `TARBALL_INVALID`. O diretório/entradas são validados antes do prefixo.
- **Sucesso:** `status=ready`, `content_hash=SHA-256` do `.tar.gz`, `source_ref=https://github.com/<owner>/<repo>/commit/<sha>`, `content_ref=https://codeload.github.com/<owner>/<repo>/tar.gz/<sha>` e diagnósticos na mesma transação; o worker F3d segue para o estágio `parsing` com o snapshot `ready` ([plataforma.md §6](plataforma.md#6-fila-worker-e-execução-f3d)). Falha → `failed`, run `failed` com o mesmo código no worker, limpeza de tarball/extração/snapshot parcial.
- Sem executar nada; submodules não são baixados/expandidos; ponteiros Git LFS são detectados e ignorados.

**Limites (`app.ingestion.limits`, calibráveis; defaults ADR-0008):**

| Propriedade | Default | Regra |
|---|---:|---|
| `max-zip-bytes` | 10 MiB (10.485.760) | ZIP comprimido acima do teto é rejeitado |
| `max-tarball-bytes` | 20 MiB (20.971.520) | Tarball baixado acima do teto é rejeitado (`TARBALL_TOO_LARGE`) |
| `max-extracted-bytes` | 50 MiB (52.428.800) | Soma dos arquivos escritos no snapshot |
| `max-files` | 10.000 | Total de entradas (arquivos e diretórios) |
| `max-file-bytes` | 2 MiB (2.097.152) | Arquivo individual acima é ignorado com diagnóstico |
| `max-compression-ratio` | 100 | Razão total (ZIP e tarball) e por entrada no ZIP |

Borda ZIP: `spring.servlet.multipart.max-file-size=10MB`, `max-request-size=11MB`, `file-size-threshold=0` (disco). GitHub: `app.ingestion.github.connect-timeout=5s`, `request-timeout=30s`, `max-redirects=3`.

**Validação de entradas (arquivo/diretório):**
- Rejeita ZIP/tarball inválido/corrompido/vazio, entrada criptografada/não suportada, caminho duplicado e conflito arquivo↔diretório.
- Rejeita caminho absoluto, `..`, `.`, `\`, `:` (drive Windows), NUL/controle, segmento vazio, caminho >1024 e resultado fora do destino após `normalize`.
- Rejeita symlink, hardlink, dispositivo, FIFO, esparso e qualquer tipo que não seja arquivo regular ou diretório; nunca cria/segue links; escrita manual `CREATE_NEW`; diretórios só como pais de arquivos.
- **ZIP aninhado** (`.zip` case-insensitive ou magic `PK\x03\x04`/`PK\x05\x06`/`PK\x07\x08`) é ignorado sem recursão; **ponteiro Git LFS** (`version https://git-lfs.github.com/spec/v1`, ≤4096 bytes) é ignorado sem extrair.
- Arquivo >2 MiB (declarado ou efetivo; lido no máximo até o limite quando o metadado não é confiável) é ignorado com diagnóstico e não entra na soma extraída.
- Entradas, tamanho extraído ou razão excedidos falham o snapshot inteiro; parciais são removidos.

**Diagnósticos:** persistidos em `diagnostic` na transação de `ready`, com `run_id`, `severity=warning`, `producer_id=ingestion`, `producer_version=1`, `path` relativo seguro e `details` JSONB; mensagens em pt-BR:

| Código | Quando | `details` |
|---|---|---|
| `FILE_TOO_LARGE` | Arquivo individual > `max-file-bytes` ignorado | `{"maxBytes","sizeBytes"}` |
| `NESTED_ARCHIVE_IGNORED` | ZIP aninhado ignorado sem recursão | `{"reason":"extension"\|"magic"}` |
| `LFS_POINTER_IGNORED` | Ponteiro Git LFS ignorado no tarball | `{}` |

## 5. Catálogo de erros de ingestão (ADR-0013)

Envelope da API `{"error":{"code","message"}}`; falhas de snapshot ficam no snapshot e, quando a execução é acionada pelo worker (F3d), são copiadas para `analysis_run.error_code`/`error_message` e o run fica `failed` (consultável em `GET /api/runs/{runId}/status`, [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d-e-status-f3d)). Mensagens pt-BR, sem caminho absoluto/conteúdo/segredo/stacktrace/SQL:

| Código | Onde | Significado |
|---|---|---|
| `INVALID_PARAMETER` | HTTP 400 | Upload/JSON malformado ou parâmetro inválido |
| `INVALID_GITHUB_URL` | HTTP 400 / snapshot failed | URL fora do padrão GitHub público suportado |
| `UNAUTHENTICATED` / `CSRF_INVALID` / `PROJECT_NOT_FOUND` | HTTP 401/403/404 | Contrato de plataforma (`plataforma.md`) |
| `ZIP_TOO_LARGE` | HTTP 413 / snapshot failed | ZIP comprimido ou staging acima de `max-zip-bytes` |
| `ZIP_INVALID` | snapshot failed | ZIP inválido/corrompido/vazio, criptografado/não suportado, duplicado ou conflito de caminhos |
| `UNSAFE_ARCHIVE_ENTRY` | snapshot failed | Caminho proibido/traversal/absoluto/`\`/`:`/controle ou symlink/hardlink/dispositivo/FIFO/especial |
| `FILE_LIMIT_EXCEEDED` | snapshot failed | Mais de `max-files` entradas |
| `EXTRACTED_SIZE_EXCEEDED` | snapshot failed | Mais de `max-extracted-bytes` escritos |
| `COMPRESSION_RATIO_EXCEEDED` | snapshot failed | Razão acima de `max-compression-ratio` |
| `REPOSITORY_NOT_FOUND` | snapshot failed | Repositório privado/inexistente/vazio, ref inexistente ou tarball 404 (resposta não distingue) |
| `GITHUB_REQUEST_FAILED` | snapshot failed | Falha de rede/timeout/`429`/`5xx`/rate limit/JSON ou metadata inválida |
| `GITHUB_REDIRECT_INVALID` | snapshot failed | Redirect fora da allowlist/HTTP/porta/credenciais, sem `Location` ou acima do máximo |
| `TARBALL_TOO_LARGE` | snapshot failed | Tarball acima de `max-tarball-bytes` |
| `TARBALL_INVALID` | snapshot failed | `.tar.gz` inválido/corrompido/vazio, prefixo ausente/divergente ou conflito de caminhos |
| `INGESTION_FAILED` | snapshot failed | Falha inesperada de staging/extração, sem detalhe interno exposto |

`FILE_TOO_LARGE`, `NESTED_ARCHIVE_IGNORED` e `LFS_POINTER_IGNORED` são diagnósticos, não falham o snapshot. Recusas de quota e kill switch da submissão (`QUEUE_FULL`, `ACTIVE_RUN_LIMIT_REACHED`, `STORAGE_LIMIT_REACHED`, `INGESTION_DISABLED`) pertencem ao contrato de plataforma ([plataforma.md §6.7 e §8](plataforma.md#67-quotas-armazenamento-e-kill-switch-f3e-2)).

## 6. Ciclo de vida e volume

- **Estados:** `Snapshot.status` `pending → ready | failed`; `AnalysisRun.status` `queued → running → succeeded | failed | cancelled` pelo worker único (estágios/progresso/cancelamento/recuperação em [plataforma.md §6](plataforma.md#6-fila-worker-e-execução-f3d)). Snapshot `ready` é imutável; `failed` não tem diretório em `snapshots/`; não há retry automático de ingestão na F3e-1. A recuperação de startup resolve somente runs `running` e, se o snapshot estava `pending`, marca-o `failed` e remove staging/parcial.
- **Layout:** `tmp/ingest/<snapshotId>.zip`/`.tar.gz` (staging), `tmp/ingest/<snapshotId>.extract` (extração), `snapshots/<snapshotId>/` (final) e `tmp/worker/<runId>/` (workspace/saída do worker, removido ao fim); staging e `tmp/worker` em [persistencia.md §5](persistencia.md#5-volume-e-artefatos). Sucesso remove staging; falha remove staging, extração e snapshot parcial; recuperação remove staging/parcial de snapshot `pending` interrompido. Exclusão de projeto remove staging dos snapshots do projeto ([persistencia.md](persistencia.md)).
- **Órfãos e retenção:** crash entre staging/download/banco/worker pode deixar temporários ou parciais; a recuperação de startup limpa parciais de runs `running` e a limpeza periódica (F3e-2) remove runs `failed`/`cancelled` após 24 h com seus snapshots/staging/volume e varre órfãos antigos de `tmp/ingest`, `tmp/worker`, `runs/` e `snapshots/` ([plataforma.md §6.8](plataforma.md#68-retenção-limpeza-e-órfãos-f3e-2)). A exclusão normal de projeto limpa DB + volume.

## 7. Testes críticos

- `ZipArchiveExtractorTest`/`ZipSubmissionServiceTest`/`ZipIngestionIntegrationTest` (F3b): extração ZIP segura, limites/ratio/diagnósticos, upload HTTP/CSRF/ownership, staging/SHA, `ready`/`failed`/limpeza, exclusão de projeto.
- `GitHubRepositoryUrlTest`: URLs válidas/inválidas, refs com `/`, hosts/SSRF/porta/userinfo/query/fragmento/traversal/tamanhos.
- `TarGzArchiveExtractorTest`: prefixo único, PAX/long path, traversal/absoluto/`\`/`:`/symlink/hardlink/FIFO, tarball corrompido/vazio, limites, ratio, >2 MiB, ZIP aninhado, magic e LFS com diagnósticos.
- `JdkGitHubTransportTest`: servidor local efêmero, headers, `302` não seguido automaticamente.
- `GitHubIngestionIntegrationTest` (HTTP real + Testcontainers + transporte falso): 202/pending/`content_hash=NULL`/run queued sem rede; 401/403/404/400/JSON; URL inválida; redirect permitido/negado/loop; metadados 401/403/403-rate-limit/404/409/429/5xx/JSON/sha/rede; tarball 404/5xx/>20 MiB/vazio/corrupto; `ready` com hash/refs/diagnósticos/staging limpo; falhas `failed`/limpo.
- `ApiIntegrationTest`/`PlatformIntegrationTest`/`Zip*` e testes de contrato/worker/frontend continuam verdes; `RunQueueIntegrationTest` (F3d) cobre ZIP/GitHub via API → worker Java real e falhas de ingestão → run `failed` com código estável; `RunLifecycleIntegrationTest` (F3e-1) cobre cancelamento queued/running e recuperação de snapshot `pending`/staging; `SubmissionQuotaIntegrationTest`/`IngestionKillSwitchIntegrationTest`/`RunCleanupServiceIntegrationTest` (F3e-2) cobrem limites de submissão, kill switch e retenção/órfãos; **JaCoCo** bundle ≥70% e `com.mirante.api`/`com.mirante.platform`/`com.mirante.ingestion`/`com.mirante.queue` ≥60%; números atuais em [estado.md](../estado.md).
