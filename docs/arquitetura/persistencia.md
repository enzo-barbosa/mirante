---
status: ativo
dono: arquitetura
atualizado: 2026-12-19
revisar_quando: mudar schema/migração, armazenamento, publicação, rollback, versões do run ou a divisão JPA/JdbcClient
---

# Arquitetura — Persistência e publicação

Dono do contrato de **persistência PostgreSQL 17 + volume, publicação atômica e rollback**. A decisão e alternativas estão em [ADR-0005](../adr/0005-persistencia-e-consulta.md) e [ADR-0004](../adr/0004-modelo-arquitetural-e-evidencia.md); a transformação em modelo em [correlacao.md](correlacao.md); a semântica do modelo em [modelo-arquitetural.md](modelo-arquitetural.md). Forma executável: migração [`V1__baseline.sql`](../../backend/src/main/resources/db/migration/V1__baseline.sql) e entidades/JPA + SQL do backend. Status em [estado.md](../estado.md).

## 1. Fronteira

PostgreSQL 17 é o sistema de registro do modelo canônico; arquivos ficam em volume local com caminho relativo. Fatos brutos **não** entram como linhas de modelo no banco: ficam em `runs/<runId>/facts/*.json` e seus metadados em `analysis_artifact`. Em F2c não há API HTTP de consulta, autenticação, ingestão nem fila (F2d/F3); `ModelQueryRepository` é a base SQL usada pelos testes/consultas internas.

## 2. Configuração

- **Banco:** `spring.datasource.url/username/password` via `SPRING_DATASOURCE_*` (default local `jdbc:postgresql://localhost:5435/mirante`, `mirante`/`mirante`, coerente com o Compose de desenvolvimento); `spring.jpa.open-in-view=false`; `spring.jpa.hibernate.ddl-auto=validate`; Flyway habilitado.
- **Volume:** `app.storage.root` via `APP_STORAGE_ROOT` (default `./data`, ignorado pelo git). Testes usam `@TempDir`/diretório temporário.
- **Dependências:** Flyway (`spring-boot-starter-flyway` + `flyway-database-postgresql`), PostgreSQL JDBC, Spring Data JPA/JDBC (`JdbcClient`), JUnit/Mockito/AssertJ; Testcontainers (`testcontainers-postgresql`, `postgres:17-alpine`) apenas em teste. Sem H2. O gate local e o CI precisam de Docker daemon para os testes de integração; o runner `ubuntu-latest` tem Docker.
- **JaCoCo:** `verify` do backend exige ≥70% de linhas (meta inicial F2), no gate e CI.

## 3. Esquema (migração `V1__baseline.sql`)

`snake_case` singular; IDs UUID gerados pela aplicação; timestamps `timestamptz`; JSONB validado na aplicação; `pg_trgm` habilitado (`CREATE EXTENSION`).

- **Metadados JPA:** `app_user(id, email unique, display_name, created_at)`; `project(id, owner_id→app_user cascade, name, created_at)`; `snapshot(id, project_id→project cascade, source_type zip|github, source_ref, content_ref, content_hash, status pending|ready|failed, root_path, timestamps)`; `analysis_run(id, snapshot_id→snapshot cascade, status queued|running|succeeded|failed, stage, progress 0..100, versions jsonb, summary jsonb, error_code, error_message, timestamps)`.
- **Artefato:** `analysis_artifact(id, run_id→run cascade, kind, producer_id, producer_version, schema_version, rel_path, sha256 varchar(64), size_bytes, created_at, UNIQUE(run_id,kind,producer_id,producer_version,rel_path))`.
- **Modelo:** `evidence(id identity, run_id, evidence_key, path, start/end line/col, source_type, producer_type, producer_id, producer_version, note, UNIQUE(run_id,evidence_key))`; `node(id identity, run_id, node_key, kind, name, qualified_name, language, module_key, parent_id→node, layer, derivation, confidence, metadata jsonb, search_text, UNIQUE(run_id,node_key))`; `edge(id, run_id, edge_key, kind, from_node_id→node, to_node_id→node, discriminator, derivation, confidence, heuristic_id, heuristic_version, attributes jsonb, UNIQUE(run_id,edge_key), UNIQUE(run_id,from,to,kind,discriminator), CHECK inferred exige confidence/heurística)`; `node_evidence(node_id,evidence_id)`; `edge_evidence(edge_id,evidence_id)`.
- **Fluxos e achados:** `flow(id, run_id, flow_key, entry_node_id→node, scope backend|e2e, builder_version, truncated, UNIQUE(run_id,flow_key))`; `flow_step(id, flow_id, step_key, parent_step_id, node_id, via_edge_id, depth, branch_index, is_primary, cycle_target_step_id, UNIQUE(flow_id,step_key))`; tabelas `finding`, `finding_anchor`, `finding_evidence` criadas para F6 (vazias em F2c); `diagnostic(id, run_id, code, severity, message, producer_id, producer_version, path, posições, details jsonb)`; `coverage(run_id PK, metrics jsonb)`.
- **Índices:** por `(run_id,kind)` em nós/arestas, `(run_id,module_key)`, `parent_id`, `(from_node_id,kind)`, `(to_node_id,kind)`, `(run_id,path)` em evidência, `flow_step(flow_id|node_id|parent)`, `diagnostic(run_id,code)`, `finding(run_id,category,rule_id)`; **GIN `pg_trgm`** em `node.search_text` (nome + qualifiedName + key em minúsculas).
- **Cascata:** excluir projeto remove snapshots, runs, artefatos/artefato-metadados, modelo, fluxos, diagnósticos e cobertura no banco (testado); arquivos órfãos do volume são limpos pela aplicação/job de F3.

## 4. Acesso híbrido

- **JPA/Hibernate:** entidades `AppUser`, `Project`, `Snapshot`, `AnalysisRun`, `AnalysisArtifact`, `Coverage` + `JpaRepository` correspondentes; `ddl-auto=validate` confere o mapeamento contra a migração.
- **`JdbcClient` (`ModelGraphWriter`):** inserção em lote/linha do modelo com SQL explícito e `RETURNING id` para mapear IDs surrogate de evidências/nós/arestas/fluxos/passos; nós recebem `parent_id` após a inserção; passos recebem `parent_step_id`/`cycle_target_step_id` após a inserção; JSONB via `CAST(:param AS jsonb)`; `search_text` preenchido na inserção. `findings` não vazio é rejeitado até F6.
- **`ModelQueryRepository`:** consultas explícitas de contagem, nó+parentKey, `edgeKinds`, `flowKeys`, `flowSteps`, cobertura e busca em `search_text` (`ILIKE` com escape) — base para F2d.
- JPA e `JdbcClient` participam da **mesma transação** de publicação (teste de rollback cobre os dois).

## 5. Volume e artefatos

- Layout: `snapshots/<snapshotId>/` e `runs/<runId>/facts/<producerId>-<producerVersion>.json`; `runId`/`snapshotId` são UUID; `producerId`, `producerVersion` e `schemaVersion` obedecem `^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$` (rejeita path traversal); `kind = facts`.
- `ArtifactStorage.storeFacts` valida tamanho máximo **64 MiB**, calcula `sha256` e tamanho em bytes UTF-8, grava temporário no mesmo diretório e move com `ATOMIC_MOVE` (fallback move), recusa sobrescrever artefato existente (`ARTIFACT_EXISTS`). Leitura/deleção só aceitam path relativo sem `/` inicial, `\`, `.` ou `..` e dentro do root (`ARTIFACT_INVALID`). Falha de leitura → `ARTIFACT_READ_FAILED`; escrita → `ARTIFACT_WRITE_FAILED`.
- `analysis_artifact` é inserido na transação de publicação com `kind`, produtor/versão, `schema_version`, `rel_path`, `sha256` e `size_bytes`. Falha de publicação remove o arquivo recém-gravado (best effort) e não cria linha; crash entre arquivo e banco pode deixar arquivo órfão, tratado na F3.

## 6. Publicação atômica, rollback e versões

1. Pipeline valida tamanho/JSON/fatos (`FactsValidator`), correlaciona e gera fluxos **fora** da transação; grava o artefato no volume.
2. `ModelPublicationService.publish` abre **uma transação**: insere evidências, nós, relações, junções, fluxos/passos, diagnósticos; salva `analysis_artifact`, `coverage` e atualiza `analysis_run` para `status=succeeded`, `stage=published`, `progress=100`, `versions`, `summary`, `finished_at`. Em sucesso, consultas só veem o run completo.
3. Em falha de publicação, a transação sofre rollback integral (nenhuma linha de modelo/artefato/cobertura fica) e o run é marcado em **transação separada (`REQUIRES_NEW`)**: `status=failed`, `stage=failed`, `error_code`, `error_message` sanitizada (≤300, sem controle), `finished_at`; falha de fatos/artefato antes da publicação também marca `failed` pela mesma via. Falha nunca sobrescreve run `succeeded`.
4. `versions` gravadas: `{modelVersion:"v0", adapters:{<workerId>:<workerVersion>}, correlationVersion:"1", flowBuilderVersion:"1", rulesetVersion:null}` (JSONB; `rulesetVersion` ausente/nulo até F6). `summary`: `{modelVersion, nodes, edges, flows, flowSteps, truncatedFlows, evidence, diagnostics, findings}`.
5. Códigos de erro de run: `FACTS_INVALID`, `CORRELATION_INVALID_REFERENCE`, `ARTIFACT_TOO_LARGE`, `ARTIFACT_INVALID`, `ARTIFACT_EXISTS`, `ARTIFACT_WRITE_FAILED`, `PUBLICATION_FAILED`, `PIPELINE_FAILED`, `RUN_NOT_FOUND`, `RUN_NOT_RUNNABLE`; `FLOW_TRUNCATED` é diagnóstico (não falha o run).

## 7. Testes críticos

- `PersistenceIntegrationTest` (Testcontainers `postgres:17-alpine`): Flyway em banco vazio + `validate`; pipeline fixture → run succeeded/versões/summary/artefato com sha256/tamanho; contagens e conteúdo em SQL de evidência/nós/arestas/junções/fluxos/passos/diagnósticos/cobertura; busca `pg_trgm`; fatos inválidos/JSON inválido/artefato existente/dados nulos → run failed sem modelo; rollback no meio da gravação (aresta duplicada) sem linhas parciais + run failed `PUBLICATION_FAILED`; cascata ao excluir projeto.
- `ArtifactStorageTest`: escrita atômica, hash/tamanho/caminho, não sobrescrita, deleção, segmentos e paths inválidos.
- `AnalysisPipelineServiceTest`: falha de publicação limpa artefato e retorna erro; exceção inesperada marca `PIPELINE_FAILED`; entradas nulas/JSON inválido/artefato existente.
- `MiranteApplicationTests`/`HealthSmokeTest`: contexto sobe com Flyway/validate/Testcontainers e health sem detalhes; `FactsSchemaFilesTest`/`ModelSchemaFilesTest`/`SchemaCheck` cobrem contratos.
