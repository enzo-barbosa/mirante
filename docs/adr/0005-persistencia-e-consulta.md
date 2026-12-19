# ADR-0005 — Persistência, consulta e imutabilidade das análises

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0008](0008-contas-fila-e-limites.md) · [modelo-arquitetural.md](../arquitetura/modelo-arquitetural.md)
- **Revisar quando:** o padrão de consulta ou o volume mudar a ponto de justificar cache/projeção materializada; ou um requisito de runtime/diff exigir outro armazenamento.

## Contexto

O modelo canônico de uma análise tem milhares de nós e dezenas de milhares de relações, com atributos específicos por kind, evidências por localização, fluxos derivados, achados e métricas. A UI consulta vizinhanças, visões por nível, fluxos, detalhes e busca; a IA reutiliza essas mesmas consultas com orçamento. A plataforma é multiusuário, roda em PostgreSQL já conhecido, e a análise precisa ser reproduzível e imutável por run. O caminho fácil seria adicionar um banco de grafo ou vetorial; o caminho de portfólio pede provar que Postgres basta até existir gatilho.

## Decisão

- **PostgreSQL 17 é o sistema de registro do modelo.** Tabelas relacionais normalizadas para entidades, nós, relações, evidências, junções, fluxos, achados, diagnósticos e cobertura; **JSONB** apenas para atributos específicos de `kind`/`attributes`/`inputs`/métricas, validados por JSON Schema na aplicação.
- **Arquivos em volume**, caminhos relativos e root configurável (`app.storage.root`): diretório imutável por snapshot (`snapshots/<id>/`) e artefatos por run (`runs/<id>/facts/*.json`). Fatos brutos **não** entram como linhas no banco: `analysis_artifact` guarda `kind`, produtor/versão, `schema_version`, `rel_path`, `sha256`, `size_bytes`. Sem CAS/dedupe no MVP.
- **Esquema:** `app_user` (para não colidir com `user`), `project` (`owner_id`), `snapshot` (origem, `content_ref`, `content_hash`, status `pending`/`ready`/`failed`, caminho), `analysis_run` (status, estágio, progresso, versões em JSONB, `summary` JSONB, erro, timestamps), `analysis_artifact`, `node`, `edge`, `evidence`, `node_evidence`/`edge_evidence`/`finding_evidence`, `flow`, `flow_step`, `finding`, `finding_anchor`, `diagnostic`, `coverage`. `snake_case` singular; JSON da API em `camelCase`.
- **Chaves e índices:** `node` tem id surrogate e `UNIQUE (run_id, key)`; `edge` tem `UNIQUE (run_id, key)` e `UNIQUE (run_id, from_node_id, to_node_id, kind, discriminator)`; índices por `(run_id, kind)`, `module_key`, `parent_id`, `from_node_id/kind`, `to_node_id/kind`, `flow_step(flow_id|node_id)`, `evidence(run_id,path)`, `finding(run_id,category,rule_id)`, `UNIQUE(run_id, fingerprint)`. Busca de símbolos com `pg_trgm` (GIN em `search_text`), sem vetores.
- **Imutabilidade e publicação atômica:** o pipeline roda fora do banco; a publicação insere modelo + fluxos + achados + cobertura + `status = succeeded` numa transação. Falhou → rollback do modelo, run fica `failed` com código; nenhuma consulta lê run parcial. Só `status`, `stage`, `progress`, `error_*`, `summary` e timestamps mudam durante a vida do run; fluxos são cache substituível com `builder_version`.
- **Visões por nível são projeções calculadas na consulta** (agrupamento por `module_key`), não tabelas materializadas; fluxos são **pré-computados** em `flow`/`flow_step` (cache derivado). Se a medição justificar cache de nível, entra depois com ADR.
- **Acesso a dados híbrido no Spring:** Flyway + `ddl-auto=validate`; JPA/Hibernate para metadados (`app_user`, `project`, `snapshot`, `analysis_run`, `analysis_artifact`, `coverage`); `JdbcClient` com SQL explícito para modelo, grafo, junções, fluxos, achados, projeções, busca e inserção em lote.
- **Propriedade e isolamento:** `owner_id` em `project`; snapshots e runs herdam o dono; toda consulta resolve recurso → snapshot → projeto → dono no serviço e responde 404 para terceiro. **Sem RLS no MVP.** Exclusão de projeto em cascata no banco; arquivos e órfãos removidos pela aplicação/job de limpeza.
- **Versionamento:** `analysis_run.versions` grava schema do modelo, adapters, correlação e ruleset; schema incompatível gera nova versão e runs antigos não são migrados à mão (reprocesso a partir dos fatos/snapshot quando necessário).

## Consequências

- Consultas de vizinhança, fluxo e detalhe são SQL indexado simples; não há segunda fonte de verdade nem sincronização de cache de grafo.
- Exclusão de projeto exige limpeza transacional do banco + remoção dos diretórios correspondentes e varredura de órfãos.
- O banco cresce por run (nós/arestas duplicados entre runs); retenção/quota por usuário (ADR-0008) controla o crescimento.
- A publicação de runs grandes precisa de inserção em lote e transação única; volume esperado no corpus é confortável para o MVP.
- A ausência de RLS exige disciplina de repositório/serviço e testes cross-user; RLS pode entrar depois como endurecimento.

## Alternativas descartadas

- **Banco de grafo dedicado (Neo4j etc.):** mais um sistema para operar/backup; travessias são limitadas e fluxos são pré-computados — Postgres cobre.
- **Modelo como documento JSONB único por run:** consulta por nó/vizinho/fluxo/achado vira `jsonb_to_recordset`/GIN e perde integridade referencial.
- **Fatos dentro do banco:** bloat e backup maior sem ganho de consulta; volume + hash resolve.
- **Fluxos só sob demanda:** acopla latência da UI à exploração do grafo e dificulta "fluxos que passam por X"; cachear é barato.
- **Projeções de nível materializadas já:** mais um artefato para manter sincronizado sem evidência de necessidade.
- **RLS desde o início:** complexidade de sessão/pool antes de existir requisito; testes de serviço cobrem o MVP.
- **Banco vetorial/embeddings:** sem caso de uso no MVP (ADR-0007).
