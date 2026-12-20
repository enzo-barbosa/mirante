---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar fontes, upload/staging, extração segura, limites, diagnósticos de ingestão ou ciclo de vida do snapshot
---

# Arquitetura — Ingestão de snapshots

Dono do contrato de **ingestão de fontes não confiáveis**: upload/staging, extração manual segura, limites, diagnósticos, erros e ciclo de vida do snapshot. A decisão está em [ADR-0009](../adr/0009-ingestao-e-codigo-nao-confiavel.md), os limites em [ADR-0008](../adr/0008-contas-fila-e-limites.md) e os códigos em [ADR-0013](../adr/0013-codigos-de-erro-da-api-em-ingles.md). Schema/volume em [persistencia.md](persistencia.md); autenticação/ownership em [plataforma.md](plataforma.md); status em [estado.md](../estado.md). **F3b cobre ZIP**; GitHub público entra na F3c, fila/worker na F3d e quotas/cancelamento/limpeza na F3e.

## 1. Fronteira

- **Fonte não confiável, nunca executada:** o ZIP é dado; não há build, script, hook, `unzip` de sistema, recursão em arquivos internos nem leitura fora do workspace. Nenhum trecho de código é copiado para banco/modelo; o snapshot contém apenas arquivos relativos.
- **F3b:** upload ZIP autenticado com staging limitado; criação de `Snapshot pending` + `AnalysisRun queued`; `SnapshotIngestionService.ingest(snapshotId, runId)` extrai o ZIP para `snapshots/<snapshotId>` (`ready` ou `failed`) e registra diagnósticos.
- **Sem execução assíncrona ainda:** o upload não dispara worker (F3d); envios ficam `pending/queued` até a fila/worker. A extração é executada pelo serviço e provada nos testes; não há deploy nesta fatia.
- **Fora da F3b:** GitHub/SSRF/tarball (F3c), fila/worker/estágios/progresso (F3d), quotas de armazenamento/usuário, cancelamento, recuperação/heartbeat e varredura de órfãos 24 h (F3e), UI/regras/IA.

## 2. Submissão ZIP

`POST /api/projects/{projectId}/snapshots/zip` (`multipart/form-data`, parte `file`):

| Situação | Resposta |
|---|---|
| Sessão ausente | 401 `UNAUTHENTICATED` |
| CSRF ausente/inválido | 403 `CSRF_INVALID` |
| Projeto ausente ou de terceiro | 404 `PROJECT_NOT_FOUND` (ownership verificado antes do staging e novamente com lock `FOR KEY SHARE` na transação) |
| Parte `file` ausente ou arquivo vazio | 400 `INVALID_PARAMETER` |
| Upload comprimido > 10 MiB | 413 `ZIP_TOO_LARGE` (limite de borda `spring.servlet.multipart` + contagem durante o streaming) |
| Sucesso | **202** `{"snapshotId","runId","status":"queued"}` |

- **Streaming/staging:** o upload é lido em blocos para `tmp/ingest/<snapshotId>.zip` (nome derivado do UUID, nunca do cliente), com SHA-256 calculado durante a cópia e teto de 10 MiB; temporário de upload é removido em falha. `content_hash` = SHA-256 do ZIP recebido; `content_ref = "zip:<sha256>"`; `source_ref` = nome base sanitizado (sem diretório/controle, ≤120 chars, fallback `upload.zip`).
- **Registro atômico:** na mesma transação do lock do projeto são criados `Snapshot` (`project_id`, `source_type=zip`, `status=pending`, `root_path=snapshots/<snapshotId>`) e `AnalysisRun` (`status=queued`, `progress=0`); falha de banco remove o staging.
- **Sem caminho do cliente:** o diretório de trabalho, o arquivo de staging e o `root_path` derivam exclusivamente do `snapshotId` gerado no servidor.

## 3. Extração segura (`SnapshotIngestionService`)

`ingest(snapshotId, runId)` exige snapshot `pending`, run `queued` pertencente ao snapshot e staging regular ≤10 MiB; extrai com Apache Commons Compress (`ZipFile`) para `tmp/ingest/<snapshotId>.extract`, e só no sucesso move atomicamente para `snapshots/<snapshotId>` e atualiza `Snapshot.status=ready` com os diagnósticos na mesma transação. Em qualquer falha: `Snapshot.status=failed`, staging/extração parcial/snapshot parcial são removidos e é lançada `IngestionException` com código estável (na F3d o worker marcará o run `failed` com o mesmo código).

**Limites (`app.ingestion.limits`, calibráveis por configuração):**

| Propriedade | Default | Regra |
|---|---:|---|
| `max-zip-bytes` | 10 MiB (10.485.760) | ZIP comprimido acima do teto é rejeitado |
| `max-extracted-bytes` | 50 MiB (52.428.800) | Soma dos arquivos escritos no snapshot |
| `max-files` | 10.000 | Total de entradas do ZIP (arquivos e diretórios) |
| `max-file-bytes` | 2 MiB (2.097.152) | Arquivo individual acima é ignorado com diagnóstico |
| `max-compression-ratio` | 100 | Razão total e por entrada no ZIP (`extraído/comprimido`) |

O limite de borda do multipart é `spring.servlet.multipart.max-file-size=10MB`, `max-request-size=11MB`, `file-size-threshold=0` (arquivo em disco, não memória).

**Validação de entradas (arquivo/diretório):**
- Rejeita ZIP inválido/corrompido/vazio, entrada criptografada/não suportada, caminho duplicado e conflito arquivo↔diretório.
- Rejeita caminho absoluto, `..`, `.`, `\`, `:` (drive Windows), NUL/controle, segmento vazio, caminho >1024 chars e qualquer resultado fora do diretório de extração após `normalize`.
- Rejeita symlink e tipos especiais por `unixMode` (somente arquivo regular e diretório são aceitos quando o tipo está presente); nunca cria links nem segue links; escrita manual com `CREATE_NEW`; diretórios só são criados como pais de arquivos.
- **ZIP aninhado** (extensão `.zip` case-insensitive ou magic `PK\x03\x04`/`PK\x05\x06`/`PK\x07\x08`) é ignorado com diagnóstico, sem recursão.
- Entrada com tamanho declarado ou efetivo > 2 MiB é ignorada com diagnóstico (lida no máximo até o limite quando o metadado não é confiável); não entra na soma extraída.
- Limite de entradas, tamanho extraído e razão de compressão excedidos falham o snapshot inteiro com o código correspondente; arquivos parciais são removidos.

**Diagnósticos:** persistidos em `diagnostic` na transação de `ready`, com `run_id`, `severity=warning`, `producer_id=ingestion`, `producer_version=1`, `path` relativo seguro e `details` JSONB; mensagem em pt-BR:

| Código | Quando | `details` |
|---|---|---|
| `FILE_TOO_LARGE` | Arquivo individual > `max-file-bytes` ignorado | `{"maxBytes","sizeBytes"}` |
| `NESTED_ARCHIVE_IGNORED` | ZIP aninhado ignorado sem recursão | `{"reason":"extension"\|"magic"}` |

## 4. Catálogo de erros de ingestão (ADR-0013)

Envelope da API `{"error":{"code","message"}}`; em falha de snapshot o código é gravado/exposto pelo run na F3d. Mensagens em pt-BR, sem caminho absoluto/conteúdo/segredo/stacktrace/SQL:

| Código | Onde | Significado |
|---|---|---|
| `INVALID_PARAMETER` | HTTP 400 | Upload ausente/vazio, multipart inválido ou parâmetro inválido |
| `UNAUTHENTICATED` / `CSRF_INVALID` / `PROJECT_NOT_FOUND` | HTTP 401/403/404 | Contrato de plataforma (`plataforma.md`) |
| `ZIP_TOO_LARGE` | HTTP 413 / snapshot failed | ZIP comprimido ou staging acima de `max-zip-bytes` |
| `ZIP_INVALID` | snapshot failed | ZIP inválido/corrompido/vazio, criptografado/não suportado, duplicado ou conflito de caminhos |
| `UNSAFE_ARCHIVE_ENTRY` | snapshot failed | Caminho proibido/traversal/absoluto/`\`/`:`/controle ou symlink/arquivo especial |
| `FILE_LIMIT_EXCEEDED` | snapshot failed | Mais de `max-files` entradas |
| `EXTRACTED_SIZE_EXCEEDED` | snapshot failed | Mais de `max-extracted-bytes` escritos |
| `COMPRESSION_RATIO_EXCEEDED` | snapshot failed | Razão total ou por entrada acima de `max-compression-ratio` |
| `INGESTION_FAILED` | snapshot failed | Falha inesperada de staging/extração, sem detalhe interno exposto |

`FILE_TOO_LARGE` e `NESTED_ARCHIVE_IGNORED` são diagnósticos, não falham o snapshot.

## 5. Ciclo de vida e volume

- **Estados:** `Snapshot.status` `pending → ready | failed`; `AnalysisRun.status` nasce `queued` e permanece assim na F3b (worker vem na F3d). Snapshot `ready` é imutável; `failed` não tem diretório em `snapshots/`.
- **Layout:** `tmp/ingest/<snapshotId>.zip` (upload), `tmp/ingest/<snapshotId>.extract` (extração), `snapshots/<snapshotId>/` (final). Sucesso remove o staging ZIP; falha remove ZIP, extração e snapshot parcial. A exclusão de projeto também remove staging de ingestão dos snapshots do projeto ([persistencia.md](persistencia.md)).
- **Órfãos:** crash entre staging e banco/worker pode deixar temporários ou diretórios parciais; a varredura/limpeza com retenção de 24 h entra na F3e. A F3b não varre `tmp/ingest` periodicamente.

## 6. Testes críticos

- `ZipArchiveExtractorTest`: diretórios/arquivos seguros, vazio, caminhos proibidos (inclusive `\` cru), symlink/FIFO, ZIP inválido/vazio/truncado, `max-files`, `max-extracted-bytes`, `max-compression-ratio`, arquivo >2 MiB e ZIP aninhado por extensão/magic com diagnósticos.
- `ZipSubmissionServiceTest`: `source_ref` sanitizado (caminho Windows/Unix, controle, vazio, tamanho).
- `ZipIngestionIntegrationTest` (HTTP real, Testcontainers PostgreSQL, perfil `test`): upload autenticado/CSRF/ownership → 202 + `Snapshot pending` + `AnalysisRun queued` + staging/SHA-256; ingestão → `ready` + arquivos relativos + diagnósticos persistidos + staging limpo; anônimo 401, CSRF 403, projeto de terceiro 404, arquivo ausente/vazio 400, >10 MiB 413; ZIP corrompido/traversal → `failed` + limpeza/nenhum arquivo fora do volume; exclusão de projeto remove staging pendente.
- `ApiIntegrationTest`/`PlatformIntegrationTest` continuam verdes (regressão F2/F3a); `ApiExceptionHandler` mapeia upload grande para 413 `ZIP_TOO_LARGE` e multipart inválido para 400.
- **JaCoCo:** bundle ≥70%, `com.mirante.api` ≥60%, `com.mirante.platform` ≥60% e `com.mirante.ingestion` ≥60% no `verify`; números atuais em [estado.md](../estado.md).
