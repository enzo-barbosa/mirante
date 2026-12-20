---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar schema/migração (inclui contas/sessão V2), armazenamento, staging de ingestão, publicação, rollback, versões do run, contrato HTTP/limites/erros da API de consulta ou a divisão JPA/JdbcClient
---

# Arquitetura — Persistência, publicação e API de consulta

Dono do contrato de **persistência PostgreSQL 17 + volume, publicação atômica, rollback e API HTTP local de consulta**. A decisão e alternativas estão em [ADR-0005](../adr/0005-persistencia-e-consulta.md) e [ADR-0004](../adr/0004-modelo-arquitetural-e-evidencia.md); a transformação em modelo em [correlacao.md](correlacao.md); a semântica do modelo em [modelo-arquitetural.md](modelo-arquitetural.md). Forma executável: migração [`V1__baseline.sql`](../../backend/src/main/resources/db/migration/V1__baseline.sql), entidades/JPA, SQL do backend e `com.mirante.api`. Status em [estado.md](../estado.md).

## 1. Fronteira

PostgreSQL 17 é o sistema de registro do modelo canônico; arquivos ficam em volume local com caminho relativo. Fatos brutos **não** entram como linhas de modelo no banco: ficam em `runs/<runId>/facts/*.json` e seus metadados em `analysis_artifact`. Em F2d existe a API HTTP local de consulta descrita na §7, **sem autenticação/ownership até a F3**; não há ingestão nem fila (F3). `ModelQueryRepository` atende consultas internas/testes; a API usa `ApiQueryRepository`.

## 2. Configuração

- **Banco:** `spring.datasource.url/username/password` via `SPRING_DATASOURCE_*` (default local `jdbc:postgresql://localhost:5435/mirante`, `mirante`/`mirante`, coerente com o Compose de desenvolvimento); `spring.jpa.open-in-view=false`; `spring.jpa.hibernate.ddl-auto=validate`; Flyway habilitado; `spring.session.jdbc.initialize-schema=never` (session tables da V2 pertencem ao Flyway).
- **Volume:** `app.storage.root` via `APP_STORAGE_ROOT` (default `./data`, ignorado pelo git). Testes usam `@TempDir`/diretório temporário.
- **Sessão/segurança:** cookie `SESSION` (`HttpOnly`, `SameSite=Lax`, `Secure` fora de `local`/`test`) e CSRF em cookie/header definidos em [plataforma.md](plataforma.md); profiles e credenciais Google via ambiente (nunca em `application*.yml` versionado).
- **Dependências:** Flyway (`spring-boot-starter-flyway` + `flyway-database-postgresql`), PostgreSQL JDBC, Spring Data JPA/JDBC (`JdbcClient`), Spring Security/OAuth2 Client e Spring Session JDBC (ADR-0008); Apache Commons Compress 1.28.0 para extração manual de arquivos (ADR-0009); JUnit/Mockito/AssertJ; Testcontainers (`testcontainers-postgresql`, `postgres:17-alpine`) apenas em teste. Sem H2. O gate local e o CI precisam de Docker daemon para os testes de integração; o runner `ubuntu-latest` tem Docker.
- **JaCoCo:** `verify` do backend exige ≥70% de linhas no bundle (meta inicial F2), ≥60% em `com.mirante.api` (F2d), ≥60% em `com.mirante.platform` (F3a) e ≥60% em `com.mirante.ingestion` (F3b), no gate e CI.

## 3. Esquema (migração `V1__baseline.sql`)

`snake_case` singular; IDs UUID gerados pela aplicação; timestamps `timestamptz`; JSONB validado na aplicação; `pg_trgm` habilitado (`CREATE EXTENSION`).

- **Metadados JPA:** `app_user(id, email unique, display_name, created_at)`; `project(id, owner_id→app_user cascade, name, created_at)`; `snapshot(id, project_id→project cascade, source_type zip|github, source_ref, content_ref, content_hash, status pending|ready|failed, root_path, timestamps)`; `analysis_run(id, snapshot_id→snapshot cascade, status queued|running|succeeded|failed, stage, progress 0..100, versions jsonb, summary jsonb, error_code, error_message, timestamps)`.
- **Artefato:** `analysis_artifact(id, run_id→run cascade, kind, producer_id, producer_version, schema_version, rel_path, sha256 varchar(64), size_bytes, created_at, UNIQUE(run_id,kind,producer_id,producer_version,rel_path))`.
- **Modelo:** `evidence(id identity, run_id, evidence_key, path, start/end line/col, source_type, producer_type, producer_id, producer_version, note, UNIQUE(run_id,evidence_key))`; `node(id identity, run_id, node_key, kind, name, qualified_name, language, module_key, parent_id→node, layer, derivation, confidence, metadata jsonb, search_text, UNIQUE(run_id,node_key))`; `edge(id, run_id, edge_key, kind, from_node_id→node, to_node_id→node, discriminator, derivation, confidence, heuristic_id, heuristic_version, attributes jsonb, UNIQUE(run_id,edge_key), UNIQUE(run_id,from,to,kind,discriminator), CHECK inferred exige confidence/heurística)`; `node_evidence(node_id,evidence_id)`; `edge_evidence(edge_id,evidence_id)`.
- **Fluxos e achados:** `flow(id, run_id, flow_key, entry_node_id→node, scope backend|e2e, builder_version, truncated, UNIQUE(run_id,flow_key))`; `flow_step(id, flow_id, step_key, parent_step_id, node_id, via_edge_id, depth, branch_index, is_primary, cycle_target_step_id, UNIQUE(flow_id,step_key))`; tabelas `finding`, `finding_anchor`, `finding_evidence` criadas para F6 (vazias até F6); `diagnostic(id, run_id, code, severity, message, producer_id, producer_version, path, posições, details jsonb)`; `coverage(run_id PK, metrics jsonb)`.
- **Índices:** por `(run_id,kind)` em nós/arestas, `(run_id,module_key)`, `parent_id`, `(from_node_id,kind)`, `(to_node_id,kind)`, `(run_id,path)` em evidência, `flow_step(flow_id|node_id|parent)`, `diagnostic(run_id,code)`, `finding(run_id,category,rule_id)`; **GIN `pg_trgm`** em `node.search_text` (nome + qualifiedName + key em minúsculas).
- **Cascata:** excluir projeto remove snapshots, runs, artefatos/artefato-metadados, modelo, fluxos, diagnósticos e cobertura no banco (testado); `ArtifactStorage.deleteDataDirectories` remove `snapshots/<id>`, `runs/<id>` e staging de ingestão `tmp/ingest/<id>*.zip|extract` após o commit (sem seguir symlinks), e a varredura de órfãos entra na F3e.
- **Contas/sessão (migração `V2__accounts_sessions.sql`, F3a):** `app_user.google_sub` (`text`, unique, nullable para linhas legadas/testes; login sempre grava) e tabelas do Spring Session JDBC `spring_session`/`spring_session_attributes` (PK/unique/FK em cascata e índices por sessão, expiração e principal). `AppUser` mapeia `google_sub`; o schema de autenticação/sessão é descrito em [plataforma.md](plataforma.md). A F3b não altera o schema: usa `snapshot(pending|ready|failed)`, `analysis_run(status=queued)` e `diagnostic` existentes.

## 4. Acesso híbrido

- **JPA/Hibernate:** entidades `AppUser`, `Project`, `Snapshot`, `AnalysisRun`, `AnalysisArtifact`, `Coverage` + `JpaRepository` correspondentes; `ddl-auto=validate` confere o mapeamento contra a migração.
- **`JdbcClient` (`ModelGraphWriter`):** inserção em lote/linha do modelo com SQL explícito e `RETURNING id` para mapear IDs surrogate de evidências/nós/arestas/fluxos/passos; nós recebem `parent_id` após a inserção; passos recebem `parent_step_id`/`cycle_target_step_id` após a inserção; JSONB via `CAST(:param AS jsonb)`; `search_text` preenchido na inserção. `findings` não vazio é rejeitado até F6.
- **`ModelQueryRepository`:** consultas explícitas de contagem, nó+parentKey, `edgeKinds`, `flowKeys`, `flowSteps`, cobertura e busca em `search_text` (`ILIKE` com escape) — base interna e dos testes.
- **`ApiQueryRepository` (F2d):** SQL somente leitura da API para resumo/cobertura, módulos/agregados, nó+evidências, vizinhança com direção/kind/limite e junções de evidência, fluxos/passos com resumos, busca `ILIKE` escapada com `LIMIT` e evidência/`snapshot.root_path` para o trecho.
- JPA e `JdbcClient` participam da **mesma transação** de publicação (teste de rollback cobre os dois).

## 5. Volume e artefatos

- Layout:
  - `tmp/ingest/<snapshotId>.zip` (upload ZIP aguardando extração), `tmp/ingest/<snapshotId>.extract` (extração temporária) e `snapshots/<snapshotId>/` (snapshot final imutável);
  - `runs/<runId>/facts/<producerId>-<producerVersion>.json` (artefato de fatos); `runId`/`snapshotId` são UUID; `producerId`, `producerVersion` e `schemaVersion` obedecem `^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$` (rejeita path traversal); `kind = facts`.
- **Ingestão ZIP (F3b, detalhes em [ingestao.md](ingestao.md)):** `ZipSubmissionService` grava staging com teto de 10 MiB e SHA-256; `content_hash` é o SHA-256 do ZIP recebido, `content_ref = zip:<sha256>`, `root_path = snapshots/<snapshotId>`, `status=pending`. `SnapshotIngestionService` extrai em `tmp/ingest/<snapshotId>.extract`, promove atomicamente para `snapshots/<snapshotId>` e marca `ready`; falhas marcam `failed` e removem ZIP, extração e snapshot parcial. Diretórios e arquivos são derivados do UUID, nunca do nome enviado; `source_ref` é só nome base sanitizado (≤120 chars).
- `ArtifactStorage.storeFacts` valida tamanho máximo **64 MiB**, calcula `sha256` e tamanho em bytes UTF-8, grava temporário no mesmo diretório e move com `ATOMIC_MOVE` (fallback move), recusa sobrescrever artefato existente (`ARTIFACT_EXISTS`). Leitura/deleção só aceitam path relativo sem `/` inicial, `\`, `.` ou `..` e dentro do root (`ARTIFACT_INVALID`). Falha de leitura → `ARTIFACT_READ_FAILED`; escrita → `ARTIFACT_WRITE_FAILED`.
- `analysis_artifact` é inserido na transação de publicação com `kind`, produtor/versão, `schema_version`, `rel_path`, `sha256` e `size_bytes`. Falha de publicação remove o arquivo recém-gravado (best effort) e não cria linha; crash entre arquivo e banco pode deixar arquivo órfão, tratado na F3.
- Diagnósticos de ingestão (arquivos ignorados/ZIP aninhado) são inseridos em `diagnostic` na mesma transação do snapshot `ready`, com `producer_id=ingestion`, `producer_version=1` e `details` JSONB (`ingestao.md`).
- Na exclusão de projeto (F3a/F3b), a remoção dos diretórios de snapshots/runs/staging de ingestão ocorre depois do commit; falha de volume é registrada sem detalhes e o órfão fica para a limpeza F3e.

## 6. Publicação atômica, rollback e versões

1. Pipeline valida tamanho/JSON/fatos (`FactsValidator`), correlaciona e gera fluxos **fora** da transação; grava o artefato no volume.
2. `ModelPublicationService.publish` abre **uma transação**: insere evidências, nós, relações, junções, fluxos/passos, diagnósticos; salva `analysis_artifact`, `coverage` e atualiza `analysis_run` para `status=succeeded`, `stage=published`, `progress=100`, `versions`, `summary`, `finished_at`. Em sucesso, consultas só veem o run completo.
3. Em falha de publicação, a transação sofre rollback integral (nenhuma linha de modelo/artefato/cobertura fica) e o run é marcado em **transação separada (`REQUIRES_NEW`)**: `status=failed`, `stage=failed`, `error_code`, `error_message` sanitizada (≤300, sem controle), `finished_at`; falha de fatos/artefato antes da publicação também marca `failed` pela mesma via. Falha nunca sobrescreve run `succeeded`.
4. `versions` gravadas: `{modelVersion:"v0", adapters:{<workerId>:<workerVersion>}, correlationVersion:"1", flowBuilderVersion:"1", rulesetVersion:null}` (JSONB; `rulesetVersion` ausente/nulo até F6). `summary`: `{modelVersion, nodes, edges, flows, flowSteps, truncatedFlows, evidence, diagnostics, findings}`.
5. Códigos de erro de run: `FACTS_INVALID`, `CORRELATION_INVALID_REFERENCE`, `ARTIFACT_TOO_LARGE`, `ARTIFACT_INVALID`, `ARTIFACT_EXISTS`, `ARTIFACT_WRITE_FAILED`, `PUBLICATION_FAILED`, `PIPELINE_FAILED`, `RUN_NOT_FOUND`, `RUN_NOT_RUNNABLE`; `FLOW_TRUNCATED` é diagnóstico (não falha o run).

## 7. API HTTP de consulta (F2d)

Superfície HTTP em `/api/runs/{runId}`, somente `GET`, descrita originalmente em F2d. **Desde F3a**, todas as rotas exigem sessão e ownership (usuário anônimo → 401 `UNAUTHENTICATED`; run de terceiro → 404 `RUN_NOT_FOUND` antes de qualquer status/recurso); autenticação, sessão, CSRF e projetos moram em [plataforma.md](plataforma.md). Só runs `succeeded` são legíveis pelo dono: `runId` ausente → 404 `RUN_NOT_FOUND`; existente em `queued`/`running`/`failed` → 409 `RUN_NOT_SUCCEEDED`. Chaves de nó/fluxo e `q` vão sempre em query string (codificadas para URL), pois contêm `/`, `#` e outros caracteres; o caminho usa apenas UUIDs e `{evidenceId}`.

| Rota (`GET /api/runs/{runId}`…) | Contrato |
|---|---|
| `/` (raiz) | `runId`, `status`, `stage`, `progress`, `versions`, `summary` e `coverage.metrics`. |
| `/overview` | `modules[]` (`key`, `name`, `qualifiedName` de nós `kind=module`; `totals`, `byKind` e `byLayer` contando nós cujo `module_key` é a chave do módulo), mais `totals`, `byKind` e `byLayer` globais de todos os nós do run (incluem `module` e nós sem módulo). `totals`: `nodes`, `types`, `functions`, `endpoints`, `tables`, `externalServices`, `unresolved`; `byLayer` usa `unknown` se `layer` for nulo. |
| `/node?key=<nodeKey>` | Nó (`key`, `kind`, `name`, `qualifiedName`, `language`, `moduleKey`, `parentKey`, `layer`, `derivation`, `confidence`, `metadata`) + `evidence[]` resolvida e ordenada por `id` (`id`, `path`, `startLine`, `startCol`, `endLine`, `endCol`, `sourceType`, `producerType`, `producerId`, `producerVersion`, `note`). Ausente → 404 `NODE_NOT_FOUND`. |
| `/neighbors?key=<nodeKey>&direction=both&kind=<kind>&limit=50` | `direction` aceita `both` (padrão), `out` ou `in`; `kind` é opcional; `limit` 1..200. Resposta `nodeKey`, `direction`, `kind`, `limit`, `truncated`, `items[]` (`direction`, `neighbor` `{key,kind,name,qualifiedName,layer}`, `edge` `{key,kind,fromKey,toKey,discriminator,derivation,confidence,heuristicId,heuristicVersion,attributes,evidenceIds}`). Ordena por `edge.key`; `both` traz cada aresta de saída/entrada uma vez (autolaço só como `out`); busca `limit+1` para `truncated`. Nó ausente → 404 `NODE_NOT_FOUND`. |
| `/flows` | `total` e `items[]` ordenados por `key` (`key`, `entryNodeKey`, `scope`, `builderVersion`, `truncated`, `stepCount`, `entryNode` resumido). |
| `/flows/detail?key=<flowKey>` | `key`, `entryNodeKey`, `scope`, `builderVersion`, `truncated`, `stepCount`, `entryNode` e `steps[]` na ordem persistida (`stepKey`, `parentStepKey`, `nodeKey`, `viaEdgeKey`, `depth`, `branchIndex`, `isPrimary`, `cycleTargetStepKey`, `node` resumido, `viaEdge` `{key,kind,fromKey,toKey,discriminator,derivation}` ou nulo na raiz). Ausente → 404 `FLOW_NOT_FOUND`. |
| `/search?q=<termo>&limit=20` | `q` sofre trim e exige 2..100 caracteres; `limit` 1..100; `ILIKE` escapado (`%`, `_`, `\`) em `node.search_text` (GIN `pg_trgm`), ordenação estável `name, node_key`, `limit+1` para `truncated`; resposta `q`, `limit`, `truncated`, `items[]` com resumo de nó. |
| `/evidence/{evidenceId}/snippet?contextLines=3&maxLines=80` | `evidenceId` é a chave `ev-…`; `contextLines` 0..20, `maxLines` 1..200. Resposta `evidenceId`, `path`, span `startLine`/`startCol`/`endLine`/`endCol`, `contextLines`, `maxLines`, `fromLine`, `toLine`, `truncated`, `lines[]` (`line`, `text` puro). Janela = span ± contexto; se exceder `maxLines`, começa em `startLine` e corta o fim com `truncated=true`. Soma dos textos ≤ 64 KiB em UTF-8, cortando em fronteira de code point com `truncated=true`. Evidência ausente → 404 `EVIDENCE_NOT_FOUND`; fonte indisponível → 404 `EVIDENCE_SOURCE_NOT_FOUND`. |
| `/findings` | `total: 0`, `items: []` até F6. |

**Erros:** envelope `{"error":{"code":"...","message":"..."}}`; `INVALID_PARAMETER` 400 (UUID, limites, `q`, direção, kind ou parâmetro obrigatório inválidos), `RUN_NOT_FOUND`/`NODE_NOT_FOUND`/`FLOW_NOT_FOUND`/`EVIDENCE_NOT_FOUND`/`EVIDENCE_SOURCE_NOT_FOUND` 404, `RUN_NOT_SUCCEEDED` 409, `INTERNAL_ERROR` 500; erros de autenticação/CSRF/projetos estão em [plataforma.md §7](plataforma.md#7-erros-de-plataforma-adr-0013). Resposta e log de erro não carregam stack trace, SQL, trecho de fonte, caminho absoluto nem segredo.

**Segurança do trecho:** `EvidenceSnippetService` lê somente sob `app.storage.root`: valida `snapshot.root_path` e `evidence.path` como relativos (rejeita vazio, absoluto, `\`, `.`, `..` e segmento vazio), resolve o caminho real (`toRealPath`) e exige que o diretório do snapshot e o arquivo estejam canonicamente dentro do root/snapshot (symlink que escape é rejeitado). Exige arquivo regular ≤ 1 MiB, decodifica UTF-8 estrito e devolve texto puro como dado JSON (sem HTML). Ausência, caminho inválido/fora, arquivo grande ou UTF-8 inválido viram o mesmo 404 genérico `EVIDENCE_SOURCE_NOT_FOUND`, sem revelar caminho ou conteúdo.

**Implementação:** `com.mirante.api` (`ApiQueryController`, `ApiQueryService`, `EvidenceSnippetService`, `ApiQueryRepository`, `ApiExceptionHandler` e DTOs) com SQL somente leitura sobre as tabelas da F2c; sem novas dependências, schema ou migração.

## 8. Testes críticos

- `PersistenceIntegrationTest` (Testcontainers `postgres:17-alpine`): Flyway em banco vazio + `validate`; pipeline fixture → run succeeded/versões/summary/artefato com sha256/tamanho; contagens e conteúdo em SQL de evidência/nós/arestas/junções/fluxos/passos/diagnósticos/cobertura; busca `pg_trgm`; fatos inválidos/JSON inválido/artefato existente/dados nulos → run failed sem modelo; rollback no meio da gravação (aresta duplicada) sem linhas parciais + run failed `PUBLICATION_FAILED`; cascata ao excluir projeto.
- `ApiIntegrationTest`: servidor HTTP real (`RANDOM_PORT`) + PostgreSQL Testcontainers/Flyway + snapshot sintético; todos os endpoints, filtros/limites/truncamento, busca com escape, snippet e casos negativos (UUID/parâmetros, run ausente/não `succeeded`, nó/fluxo/evidência ausentes, caminho `../`/absoluto, UTF-8 inválido, >1 MiB, snapshot root inválido), envelope sem vazamento.
- `EvidenceSnippetServiceTest`: janela/contexto, `maxLines`, teto de 64 KiB em code point, path traversal/absoluto/`\`, symlink para fora do snapshot/root, arquivo ausente/diretório/>1 MiB/UTF-8 inválido, span fora do arquivo e snapshot root ausente.
- `ApiExceptionHandlerTest`: catálogo 400/409/500 e sanitização do erro inesperado.
- `ArtifactStorageTest`: escrita atômica, hash/tamanho/caminho, não sobrescrita, deleção, segmentos e paths inválidos.
- `AnalysisPipelineServiceTest`: falha de publicação limpa artefato e retorna erro; exceção inesperada marca `PIPELINE_FAILED`; entradas nulas/JSON inválido/artefato existente.
- `MiranteApplicationTests`/`HealthSmokeTest`: contexto sobe com Flyway/validate/Testcontainers e health sem detalhes; `FactsSchemaFilesTest`/`ModelSchemaFilesTest`/`SchemaCheck` cobrem contratos; JaCoCo exige ≥70% do backend e ≥60% dos pacotes `com.mirante.api` e `com.mirante.platform`.
- `PlatformIntegrationTest`/`ProductionSecurityProfileTest`/`GoogleOAuth2UserServiceTest` (F3a): sessão JDBC/CSRF/cookies, login Google vs local/test, projetos e ownership — detalhes em [plataforma.md §8](plataforma.md#8-schema-e-testes-críticos).
- `ZipArchiveExtractorTest`/`ZipSubmissionServiceTest`/`ZipIngestionIntegrationTest` (F3b): upload ZIP, staging/hash, extração segura, limites, diagnósticos, falhas/limpeza e ownership — detalhes em [ingestao.md §6](ingestao.md#6-testes-críticos); JaCoCo exige ≥60% em `com.mirante.ingestion`.
