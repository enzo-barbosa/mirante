# Spike de extração na Editalux — F1

> **Data:** 2026-12-19
> **Status:** registrado; decisão em [ADR-0012](../adr/0012-parser-java-e-contrato-de-fatos.md)
> **Natureza:** snapshot datado (não é dono de regra). Apenas números agregados: nenhum código-fonte, segredo ou detalhe interno da Editalux é reproduzido neste repositório público.

## 1. Pergunta e método

Qual estratégia de extração dá resolução semântica suficiente para o modelo e os fluxos do MVP **sem executar build** do projeto analisado — JavaParser + SymbolSolver (source-only) × Eclipse JDT para Java/Spring — e o TypeScript Compiler API cobre React/TS e chamadas HTTP?

- Harnesses descartáveis fora do repositório (`/tmp/opencode/mirante-f1-spike`), com leitura somente do checkout local da Editalux; **nenhum código do spike foi promovido**.
- **JavaParser 3.29.0 + SymbolSolver** (`JavaParserTypeSolver` do `src/main/java` + `ReflectionTypeSolver` só da JVM; **sem jars do projeto**), JAVA_21.
- **Eclipse JDT Core 3.47.0** (sourcepath do `src/main/java`, bindings com recovery, classpath vazio + JVM bootclasspath). A 3.48.0 exige Java 25 (class file 69) e não roda no Java 21; ficou registrado como custo de setup.
- **TypeScript 5.7.3 Compiler API** com o `tsconfig` real do frontend; nenhum `npm`/build do projeto executado.
- **Auditoria de endpoints:** contagem manual das anotações de mapping dos controllers (96 anotações − 19 `@RequestMapping` de classe = **77 endpoints**).

**Corpus:** backend Java — 380 arquivos, 28.361 linhas, 20 controllers, 27 migrations SQL; frontend — 122 arquivos TS/TSX (sem testes), 16.815 linhas.

## 2. Backend Java/Spring — JavaParser × JDT

| Métrica | JavaParser + SymbolSolver | Eclipse JDT 3.47 |
|---|---|---|
| Arquivos parseados | 380/380 | 380/380 |
| Erros/problemas de compilação | 0 erros de parse | 5.341 problemas (tipos externos ausentes; bindings com recovery) |
| Tipos | 473 (218 classes, 32 interfaces, 36 enums, 187 records) | 250 (só classe/interface no contador do harness; não comparável) |
| Métodos | 1.123 (+ 190 construtores) | 1.342 (contagem inclui membros de anotação/record; não comparável) |
| **Endpoints (auditoria)** | **77/77 (100%)**, 77 distintos, 0 expressões de path não resolvidas | não avaliado (mesma fonte de anotações) |
| Chamadas (call sites) | 8.252 | 8.251 |
| Resolvidas (todas) | 5.475 (**66,4%**) | 5.815 (**70,5%**) |
| Resolvidas para tipo do projeto | 2.744 (33,3%) | 2.990 (36,2%) |
| **Receptor do projeto** | 3.996 candidatas → 2.696 (**67,5%**) | 4.659 → 3.042 (**65,3%**) |
| Chamadas implícitas/`this` | 967 → 758 (**78,4%**) | — |
| Tempo (parse + resolução) | 2,1 s + 5,2 s = ~7,5 s (wall 8,1 s) | ~3,8 s (wall 4,3 s) |
| Pico de RSS (JVM `-Xmx2g`) | ~594 MB | ~323 MB |

- **Leitura:** JDT melhora o total de chamadas resolvidas em **+4,1 p.p.** (mais bindings de bibliotecas/JDK), mas fica **pior** na taxa com receptor do projeto (−2,2 p.p.) e exige mais configuração/versão; o ganho não chega perto do critério de materialidade (≥15 p.p.). **JavaParser é preferível**, com ressalva pela cobertura bruta.
- **Endpoints:** 77/77, todos com path literal/array simples; nenhuma expressão dinâmica — anotações compostas/constantes/SpEL ainda precisam virar `unresolved`/diagnóstico.
- **Entidades e migrations:** 27 `@Entity`, 27 `@Table`, 27 tabelas em migrations — **27/27 (100%)** casaram por nome de tabela/anotação (comparação de nomes, não semântica de constraints).
- **DI:** 835 campos `final` (325 com tipo do projeto), 597 parâmetros de construtor (321 do projeto), 0 `@Autowired`, 105 tipos com injeção de projeto — injeção por construtor é capturável sintaticamente.
- **Sinais de modelo:** 20 `@RestController`, 61 `@Service`, 31 `@Repository`, 132 `@Transactional`, 9 `@Scheduled`, 2 `@EventListener`, 0 `@Async`, 1 uso de `CompletableFuture`.
- **Por que 2.777 chamadas não resolvem (source-only):** `UnsolvedSymbolException` em quase tudo — predominam acessores gerados por Lombok (`getX`/`setX` ausentes do AST), métodos CRUD herdados de interfaces do Spring Data (`save`/`findById`), assinaturas que citam tipos externos (ex.: `ObjectMapper`, `ObjectNode`), logger/SLF4J, além de chamadas a bibliotecas/JDK não presentes no classpath.

## 3. Frontend React/TypeScript — TypeScript Compiler API

| Métrica | Resultado |
|---|---|
| Arquivos no programa (sem testes) | 122 |
| Componentes de UI (funções que retornam JSX) | **96** |
| Funções nomeadas / nós função-like | 323 / 917 |
| Relação `renders` | **450 call sites**, 224 pares distintos (pós-correção de ordem entre arquivos) |
| Chamadas HTTP encontradas | **72** — 30 GET, 29 POST, 8 PUT, 5 DELETE |
| Forma da URL | 39 literais, 33 templates com `{}` normalizado, **0 dinâmicas** |
| Receptor resolvido pelo checker | 72/72 |
| **Casuais com endpoint (método + path normalizado)** | **72/72 (100%)** |
| Base URL | cliente `api` central com `baseURL` vindo de variável de ambiente (`?? ''`), mais 1 `fetch` de streaming SSE |
| Diagnósticos do programa | 2 (configuração de tipos do harness: `vite/client`, `vitest/globals`; não apontam para erros do código analisado) |
| Tempo | ~6,0 s |

- **Leitura:** a convenção de centralizar chamadas em um cliente `api`/`axios` mais `fetch` tornou o casamento exato método+path viável e 100% para este corpus. Os 96 componentes e 224 relações `renders` mostram que o grafo de UI é extraível, mas a detecção de componentes/renders é sintática (função com JSX) e precisa de fixtures negativas.
- **Limite:** o harness reconhece `api`/`axios`/`fetch`; wrappers arbitrários, URL montada em runtime, clientes gerados por OpenAPI e reexports exigem heurística/`unresolved` em F2/F5. A normalização de path variável (`{}`) pode gerar ambiguidade em projetos com rotas colidindo — a correlação deve manter candidatos.

## 4. Esboço dos três fluxos

Métricas dos métodos traçados (incluem chamadas a JDK/bibliotecas dentro desses métodos; não são só chamadas internas do projeto):

| Operação | Frontend → endpoint | Chamadas nos métodos traçados | Resolvidas | Não resolvidas (categorias) |
|---|---|---|---|---|
| **Mensagem de chat** (SSE) | `POST /api/conversas/{}/mensagens` (template, match exato) | 125 | **103 (82,4%)** | 22 — Lombok getters/setters, `save` herdado do Spring Data, assinatura com tipo externo (`ObjectMapper`), logger |
| **Busca** | `GET /api/busca` (literal, match exato) | 72 | **69 (95,8%)** | 3 — logger (2), encadeamento de lambda/Map (1) |
| **Criar Radar** | `POST /api/alertas/monitores` (literal, match exato) | 65 | **57 (87,7%)** | 8 — setters Lombok, `save` herdado, tipo externo de JSON |
| **Total** | 3/3 casados | **262** | **229 (87,4%)** | 33 (12,6%), todos explicitáveis |

Hops principais resolvidos em todos os fluxos: frontend → endpoint → controller → service(s) → dependências de domínio (busca/embedding/rerank/validação/plano/escopo) e `LlmClient`/repositórios quando a assinatura é resolvível. O que fica `unresolved` de forma recorrente: chamadas a métodos CRUD herdados de `JpaRepository` (Spring Data), acessores gerados por Lombok, métodos cujo parâmetro/retorno usa tipo externo não presente, e logging. Fronteiras assíncronas (`Executor.execute` + lambda, SSE) são visíveis como chamadas resolvidas a APIs JDK; a implementação concreta por trás de interfaces/beans Spring não é resolvida estaticamente (esperado).

## 5. Limitações e validade

- **Source-only é o teto:** sem classpath, bibliotecas externas e tipos gerados reduzem a cobertura e contaminam chamadas de projeto cuja assinatura cita esses tipos; o número de 66,4% (total) / 67,5% (receptor de projeto) não deve ser lido como "conhecimento do sistema"; é o piso estrito do parser sem jars.
- **Métricas de fluxo ≠ cobertura do codebase:** 87,4% é a taxa dentro dos métodos dos três fluxos; o codebase inteiro resolve menos. Ambas devem entrar no `Coverage` do modelo (por categoria/diagnóstico).
- **Nomes de tabela:** o match 27/27 é textual (anotação/naming) contra `CREATE TABLE`; não valida herança, schema, colunas, constraints ou SQL nativo.
- **JDT:** 3.48.0 exige Java 25; 3.47.0 rodou com recovery e muitos problemas; não foi feita tentativa com classpath Maven (fora do source-only). O harness não extraiu endpoints/entidades JDT, só chamadas/tipos/métodos — comparação de tipos/métodos não é homogênea.
- **Observação única:** um único corpus e uma execução; tempo/RSS variam com JVM/Warmup. Não inclui repositórios com SpEL, reflexão, geração de código, Kotlin ou múltiplos módulos.
- **Privacidade:** nenhum arquivo-fonte, trecho, segredo ou nome interno da Editalux foi versionado; os dados brutos do harness ficaram no diretório temporário descartado.

## 6. Conclusão para a decisão

1. **Java:** adotar **JavaParser 3.29.0 + SymbolSolver, source-only** para F2 (JDT não compensa; endpoints 100%; três fluxos reconstruíveis com 87,4% das chamadas dos métodos e todas as lacunas explícitas), registrando a **ressalva** de que a cobertura por receptor de projeto no codebase é 67,5% (abaixo da referência de ~85%). F2 deve transformar as categorias conhecidas em regras determinísticas (Lombok, Spring Data herdado, assinaturas com tipos externos, logging) e medir cobertura por categoria; se ainda insuficiente, novo ADR avalia classpath via Maven Resolver **sem executar build**.
2. **Frontend:** adotar **TypeScript Compiler API 5.7** com o `tsconfig` do projeto; emitir `HttpCallFact` e `renders`; manter candidatos/`unresolved` para wrappers/URLs dinâmicas.
3. **Contrato:** `contracts/schemas/facts/v0/facts.schema.json` — fatos normalizados por worker, com spans de evidência e diagnósticos; `http_calls` vira aresta na correlação (não no worker).
4. **Decisão registrada em [ADR-0012](../adr/0012-parser-java-e-contrato-de-fatos.md)**, status **Aceita com ressalva**.
