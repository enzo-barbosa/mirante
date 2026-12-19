# ADR-0002 — Stack do produto e empacotamento

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0005](0005-persistencia-e-consulta.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [visao-geral.md](../arquitetura/visao-geral.md)
- **Revisar quando:** uma versão da stack perder suporte, o spike de parser exigir outro runtime, ou o custo de empacotamento superar o benefício.

## Contexto

O autor domina Java, Spring Boot, React, TypeScript, PostgreSQL e Docker — a mesma base da Editalux. A análise precisa de um runtime Java para ler Spring/JVM com precisão e de um runtime Node para o TypeScript Compiler API ler React/TS com semântica. A máquina de desenvolvimento tem Java 21, Node 24, Docker 29/Compose 5 e Ubuntu x86_64; Maven não está instalado globalmente. Metas de simplicidade, portfólio e operação na VPS compartilhada.

## Decisão

- **Backend:** Java 21 + Spring Boot 4.2.0 + Maven Wrapper (`./mvnw`, Maven 3.10.3 via wrapper) — sem exigir Maven global.
- **Frontend:** React 19 + Vite 6.4 + TypeScript 5.7 em modo `strict`; Node 24 fixado em `.nvmrc` (raiz) e `engines` do `frontend/package.json`.
- **Worker TS:** Node 24 com TypeScript Compiler API (ADR-0003); o worker Java roda na JVM 21.
- **Banco:** PostgreSQL 17 (`postgres:17-alpine`), sem a extensão pgvector; o `pg_trgm` (contrib padrão) é usado para busca textual. Instância e volume próprios, separados da Editalux (que usa pgvector/pg15).
- **Docker/Compose:** imagem de runtime única com **JRE 21 + Node 24 + SPA estático** (base Debian slim preferida para evitar surpresas de `musl` com binários nativos; tag exata definida no Dockerfile); build multi-stage (Maven 3.9/Temurin 21 para o backend, `node:24-alpine` para o SPA); PostgreSQL em container separado. Em dev, `docker compose` sobe PostgreSQL 17 em `localhost:5435` (5432–5434 já ocupadas por outros projetos) e pgAdmin apenas no profile `tools`, nunca exposto em produção.
- **Repositório:** monorepo com pastas de topo `backend/`, `frontend/`, `workers/` (F2/F5), `contracts/`, `docs/`, `scripts/`. Backend não fica na raiz porque há três toolchains.

## Consequências

- A imagem final carrega dois runtimes (JRE + Node); o build é multi-stage e um pouco mais longo.
- O banco local usa porta 5435 para não conflitar com os projetos existentes; produção não publica a porta do PostgreSQL.
- O frontend e o worker TS compartilham a linha do Node 24; upgrade de Node é uma tarefa coordenada.
- Maven Wrapper versionado garante build reproduzível sem Maven global; a versão do Spring Boot fica pinada no `pom.xml` do backend.
- pgAdmin é ferramenta opcional de desenvolvimento, não componente da aplicação nem do deploy.

## Alternativas descartadas

- **Backend em Node/TS + worker Java:** trocaria Spring Boot (domínio e sinal de portfólio) sem eliminar o segundo runtime.
- **Tudo em Java com tree-sitter para TS:** elimina o Node, mas perde resolução semântica em React/TS (ADR-0003).
- **PostgreSQL 15 com pgvector:** sem uso de vetores no MVP; 17 é a versão estável já disponível no ambiente.
- **Workers como containers/serviços separados:** mais peças de infraestrutura para uma única VPS; subprocessos na mesma imagem já isolam memória/tempo.
- **Electron/Tauri, Kubernetes ou object storage gerenciado:** complexidade sem gatilho.
