# ADR-0017 — Análise de monorepos e múltiplos workspaces

- **Status:** Aceita
- **Data:** 2026-12-23
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0002](0002-stack-e-empacotamento.md) · [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [ADR-0012](0012-parser-java-e-contrato-de-fatos.md) · [analisadores.md](../arquitetura/analisadores.md) · [correlacao.md](../arquitetura/correlacao.md)
- **Revisar quando:** um layout de monorepo comum não for coberto, o contrato `facts v0` precisar de campos novos para múltiplos módulos/workspaces ou um worker precisar de resolução entre workspaces.

## Contexto

O worker Java tratava somente um projeto Maven na raiz do snapshot (`pom.xml`, `src/main/java`, `src/main/resources`). O worker TypeScript reconhecia apenas `frontend/tsconfig.json` ou `tsconfig.json` na raiz. Em um monorepo — incluindo o próprio Mirante, com backend em `backend/` e frontend em `frontend/` — o worker Java não encontrava o POM e o modelo ficava só com o frontend, sem endpoints, tipos ou fluxos backend.

O produto precisa analisar layouts reais de monorepo source-only, sem executar Maven/npm/build e sem aumentar a superfície de segurança.

## Decisão

- **Java/Maven multi-projeto:** o worker descobre todos os `pom.xml` regulares dentro do snapshot (incluindo `backend/`, `server/`, agregadores Maven e módulos aninhados), com limite de **50 módulos**, profundidade máxima de **16** níveis e diretórios ignorados (`target`, `.git`, `node_modules`, `dist`, `build`, `coverage`, `out`, `.idea`, `.gradle`, `data`). Cada `pom.xml` vira um nó `module` com a mesma chave `module:maven:<groupId>:<artifactId>` (coordenadas do próprio POM ou herdadas do `<parent>`); chaves duplicadas geram diagnóstico `MAVEN_MODULE_DUPLICATE` e o POM posterior em ordem de caminho é ignorado. O nó de módulo mantém o metadata atual e usa como evidência o caminho relativo do POM (`backend/pom.xml`, etc.).
- **Análise Java unificada por snapshot:** todos os módulos encontrados compartilham um único índice de tipos/SymbolSolver, permitindo resolver chamadas entre módulos; cada tipo/função/endpoint/tabela/evidência pertence ao `moduleKey` do seu módulo e todos os caminhos são relativos à raiz do snapshot. Migrations (`src/main/resources/db/migration`) e configuração allowlist (`src/main/resources`) são lidas por módulo, mas convergem para o mesmo modelo. Módulos agregadores (`<packaging>pom</packaging>` ou com `<modules>`) sem `src/main/java` não geram `JAVA_SOURCE_ROOT_NOT_FOUND`.
- **Fallback legado:** se nenhum `pom.xml` existir, o worker mantém o comportamento anterior: analisa `src/main/java` na raiz com `moduleKey=null` e emite `POM_NOT_FOUND`. Se houver apenas POM inválido/symlink, também analisa a raiz como antes, preservando diagnósticos e fixtures existentes.
- **TypeScript/React multi-workspace:** o worker descobre diretórios com `tsconfig.json` (arquivo regular ou symlink, que continua gerando `TSCONFIG_INVALID`), ignorando os mesmos diretórios de build/dependências, com limite de **20 workspaces** e profundidade máxima de **12**. São analisados os workspaces-folha (um `tsconfig.json` ancestral é ignorado quando existe workspace descendente), preservando a regra anterior de preferir `frontend/tsconfig.json` a um `tsconfig.json` de raiz. Cada workspace tem seu próprio programa TypeScript/config e gera um nó `module:frontend:<nome>` (nome do `package.json` ou `frontend` como fallback); em colisão de nome, os workspaces seguintes recebem sufixo determinístico de hash do caminho relativo. Nós/evidências continuam com caminho relativo à raiz do snapshot; os fatos dos workspaces são agregados em ordem determinística (nós/arestas por chave, HTTP calls por ordenação canônica, cobertura somada). Workspaces são analisados isoladamente: imports que atravessam workspaces não são resolvidos nesta versão e permanecem sem relação/`unresolved` conforme o caso.
- **Orquestrador:** o worker TypeScript é executado quando o snapshot tem diretório real `frontend/` (mesmo sem tsconfig, mantendo o diagnóstico `TSCONFIG_NOT_FOUND`) ou qualquer `tsconfig.json` dentro do limite de profundidade/ignorados.
- **Compatibilidade:** `facts v0`, `model v0`, schema, persistência, API e UI não mudam de contrato; múltiplos nós `module` e `moduleKey` já são suportados pelo correlacionador/modelo. O worker Java/TS continua determinístico, sem rede e sem executar código do snapshot; os limites protegem contra snapshots patológicos.

## Consequências

- O Mirante passa a analisar a si mesmo com backend Spring Boot e frontend React no mesmo run, além de layouts comuns de monorepo (`backend/`, `apps/*`, `packages/*`, Maven multi-módulo).
- Novos diagnósticos: `MAVEN_MODULE_LIMIT_EXCEEDED`, `MAVEN_MODULE_DUPLICATE`, `FRONTEND_WORKSPACE_LIMIT_EXCEEDED`, `FRONTEND_DISCOVERY_LIMIT_EXCEEDED` (além dos já existentes de POM/tsconfig).
- Resolução de chamadas entre módulos Java melhora com o índice compartilhado; imports entre workspaces TypeScript não são resolvidos automaticamente (evolução futura exige decisão própria).
- O fallback legado mantém fixtures e snapshots sem POM funcionando; limites e logs continuam sem segredos.

## Alternativas descartadas

- **Exigir um POM na raiz do repositório:** deixaria monorepos como o próprio Mirante sem backend e forçaria reempacotar o projeto analisado; não serve ao produto.
- **Executar Maven/npm para descobrir módulos:** viola o source-only e o threat model (ADR-0009).
- **Um worker por módulo/workspace com processos separados:** mais processos e coordenação para uma VPS pequena; o worker único com índice unificado resolve o caso atual.
- **Mesclar todos os `tsconfig`s em um único programa:** conflitos de `include`/`paths`/tipos entre apps e risco de vazamento de arquivos; análise isolada por workspace é mais previsível.
- **Mudar `factsVersion` agora:** os campos existentes já representam múltiplos módulos sem quebra; uma futura semântica de dependências entre workspaces pode exigir v0→v1 com ADR próprio.
