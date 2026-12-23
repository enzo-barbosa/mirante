---
status: ativo
dono: arquitetura
atualizado: 2026-12-23
revisar_quando: um extrator, chave, heurística, limite, diagnóstico, métrica de cobertura, bloco ruleFacts, descoberta de monorepo/workspaces ou campo de fatos mudar; nova versão de schema ou de worker
---

# Arquitetura — Analisadores (workers Java/Spring e TypeScript/React)

Dono único dos contratos de **extração/resolução dos workers Java/Spring (F2, §1–§6) e TypeScript/React (F5a, §7)** e da emissão de **fatos**. A forma executável é o JSON Schema [`contracts/schemas/facts/v0/facts.schema.json`](../../contracts/schemas/facts/v0/facts.schema.json); se doc e schema divergirem, o schema vence e este doc é corrigido. A semântica do modelo canônico, das relações e dos fluxos mora em [modelo-arquitetural.md](modelo-arquitetural.md); a decisão de parser e a ressalva de cobertura, em [ADR-0012](../adr/0012-parser-java-e-contrato-de-fatos.md) e na [análise de cobertura F2b](../analises/2026-12-19-cobertura-f2b.md). Status de implementação só em [estado.md](../estado.md).

## 1. Fronteira e entrada

O worker Java é um processo standalone (Maven próprio em `workers/java/`, Java 21, fat jar) invocado pelo orquestrador como subprocesso. Em **F2a + F2b** ele faz extração estrutural e resolução de chamadas **source-only**: não executa build, Maven, script, hook ou annotation processor do snapshot, não faz rede, não correlaciona, não persiste e não lê segredos do servidor. O ambiente sanitizado, timeout e teto de memória são responsabilidade do orquestrador (F2c/F3).

- **Layout reconhecido (F8a):** descoberta de todos os `pom.xml` regulares/symlink do snapshot em qualquer profundidade (até **16** níveis), ignorando `target`, `.git`, `node_modules`, `dist`, `build`, `coverage`, `out`, `.idea`, `.gradle`, `data`, `test`, `tests`, `__tests__`, `fixtures`, `__fixtures__`, `e2e` e `playwright`; teto de **50** módulos (extras ignorados com `MAVEN_MODULE_LIMIT_EXCEEDED`). Cada POM vira um módulo Maven com seu `src/main/java`, migrations em `src/main/resources/db/migration/**/*.sql` e config allowlist em `src/main/resources/`; um módulo agregador (`<packaging>pom</packaging>` ou com `<modules>`) sem fontes não gera `JAVA_SOURCE_ROOT_NOT_FOUND`. Sem nenhum POM, mantém o fallback legado: analisa `src/main/java` na raiz com `moduleKey=null` e diagnóstico `POM_NOT_FOUND`.
- **Limites:** symlinks não são seguidos e viram diagnóstico; arquivo de texto acima de 1 MiB (`ExtractionLimits.MAX_TEXT_FILE_BYTES`) é ignorado com diagnóstico antes de ler/parsear; UTF-8 inválido também é diagnosticado e ignorado; coordenadas Maven duplicadas geram `MAVEN_MODULE_DUPLICATE` e o POM posterior em ordem de caminho é ignorado.
- **Resolução de símbolos:** JavaParser 3.29.0 + `JavaSymbolSolver` com `JavaParserTypeSolver` de todas as raízes `src/main/java` dos módulos e `ReflectionTypeSolver` restrito à JRE (`JRE_ONLY`); **sem jars do projeto/classpath**, sem rede. O índice de tipos é compartilhado entre módulos (chamadas cross-module podem ser resolvidas) e cada nó/evidência guarda o `moduleKey` do seu módulo e o caminho relativo à raiz do snapshot. Falha de resolução nunca é silenciosa: vira heurística versionada ou nó `unresolved`/diagnóstico.
- **CLI:** `java -jar mirante-java-worker.jar --root <snapshot> --output <facts.json>` (também `--help`).
  - Saída `0`: sucesso; stdout vazio; arquivo escrito em UTF-8, JSON compacto terminado em `\n`.
  - Saída `1`: falha operacional (raiz inexistente/não-diretório, falha de escrita); mensagem curta em stderr, sem stack trace, sem tocar `--output`.
  - Saída `2`: uso inválido (argumento ausente/desconhecido/duplicado, caminho inválido); imprime uso em stderr.
  - **Escrita atômica:** cria diretórios-pai, escreve temporário no mesmo diretório do destino e move com `ATOMIC_MOVE` + `REPLACE_EXISTING` (fallback para move com replace se o FS não suportar); em falha o temporário é removido e um output existente permanece intacto.
- **Determinismo:** sem relógio, aleatoriedade ou rede. Nós, relações, diagnósticos e mapas são ordenados por chave/código; listas e mapas (`metadata`, `attributes`, `details`, `coverage.metrics`) têm ordem canônica; a mesma entrada com a mesma versão produz os mesmos bytes.

## 2. Artefato de fatos v0

O worker emite um `FactsArtifact` com `factsVersion = "v0"`, `workerId = "java-analyzer"`, `workerVersion = "0.1.0"`, `language = "java"`, `nodes[]`, `edges[]`, `httpCalls[]` (vazio no Java), `diagnostics[]`, `coverage` (aditivo opcional no schema; sempre emitido pelo worker) e `ruleFacts` (aditivo opcional no schema, sempre emitido pelo worker Java; ausente no worker TS — ver §2.3). Campos nulos são omitidos; a validação contra o schema faz parte dos testes.

- **Evidência** é embutida no nó/relação (`path` relativo ao snapshot com `/`, sem `..` nem barra inicial; `startLine`/`startCol`/`endLine`/`endCol` 1-based inclusivos; `sourceType` `code`/`migration`/`manifest`/`config`). Código usa spans do JavaParser; tabelas usam o `CREATE TABLE`; módulo usa `<artifactId>` no POM do módulo (`pom.xml` ou `<módulo>/pom.xml`); config allowlist usa a linha do valor. Em monorepos, todos os caminhos de evidência permanecem relativos à raiz do snapshot.
- **Derivação:** `direct` (sintaxe/DDL chave, alvo não resolvido, cliente externo sem resolução semântica), `resolved` (resolução semântica determinística direta de tipo/função/construtor) e `inferred` (heurística versionada com `heuristicId`/`heuristicVersion`/`confidence`). Não há `observed_runtime` nem aresta `http_calls` (nasce na correlação).
- **Relações emitidas pelo worker:** `depends_on` (DI), `extends`, `implements`, `handled_by` (endpoint → handler), `maps_to` (entidade → tabela), `calls` (função → função), `reads`/`writes` (função de repositório → tabela), `calls_external` (função → `external_service` ou `unresolved`). `renders` é emitida pelo worker TS (F5a, §7); `http_calls` nasce na correlação a partir de `HttpCallFact` (F5b).
- **Cobertura no worker:** `coverage.metrics` é objeto de inteiros calculados na execução (nunca digitados à mão). A correlação (F2c) agrega esses números, `unresolved` e diagnósticos no `Coverage` do modelo; não há percentuais no artefato.

### 2.1 Métricas de cobertura (`coverage.metrics`)

| Métrica | Definição |
|---|---|
| `java_files`, `java_parsed` | arquivos `.java` regulares descobertos / parseados com sucesso |
| `call_sites` | chamadas de método processadas + construções explícitas de tipo do projeto com construtor modelado (não conta `new` externo nem construtor implícito/default/canônico sem declaração) |
| `calls_resolved` / `calls_inferred` / `calls_unresolved` / `calls_ignored_logging` / `external_calls` | classificação de cada `call_site`; `external_calls` = chamadas de cliente HTTP com `external_service` resolvido; externas sem alvo contam em `calls_unresolved` |
| `calls_ambiguous_sites` | subconjunto de `calls_inferred` com mais de um candidato (uma aresta `inferred` `low` por candidato) |
| `calls_by_heuristic.<id>` | sites classificados por cada heurística (`lombok-accessor`, `record-accessor`, `spring-data-crud`, `project-receiver-fallback`, `logging-ignored`, `http-client-pattern`) |
| `calls_unresolved_by_reason.<reason>` | `symbol_not_found`, `ambiguous`, `dynamic`, `unsupported` |
| `calls_implicit_receiver` | chamadas sem escopo explícito (`this`/`super`/implícito) |
| `calls_project_receiver` | chamadas cujo alvo/receptor é do projeto; inclui construtores do projeto e exclui chamadas tratadas como cliente externo/logging |
| `calls_project_receiver_resolved` / `_inferred` / `_unresolved` | decomposição de `calls_project_receiver`; a soma é `calls_project_receiver` |
| `external_urls_unresolved` | tentativas de cliente HTTP sem `external_service` normalizável (URL/config/mapeamento) |
| `reads` / `writes` | relações de acesso a dados emitidas (por função/query de repositório → tabela) |
| `synthetic_functions` | funções sintéticas distintas criadas por heurística (Lombok/record/Spring Data) |

Invariantes: `call_sites = calls_resolved + calls_inferred + calls_unresolved + calls_ignored_logging + external_calls`; `calls_project_receiver = resolved + inferred + unresolved` (≤ `call_sites`). Logging ignorado não vira nó/aresta `unresolved`.

### 2.2 Catálogo de diagnósticos

`severity` é diagnóstico (`warning`), não erro de execução; `details` é objeto ordenado com dicas sanitizadas (sem blocos de código/valores de argumento, limitadas a 160/200 caracteres).

| Código | Gatilho |
|---|---|
| `POM_NOT_FOUND` / `POM_TOO_LARGE` / `POM_INVALID` | Nenhum POM no snapshot (fallback raiz)/POM acima do limite/XML malformado, DTD/entidade externa rejeitada, sem `artifactId` ou falha de leitura |
| `MAVEN_MODULE_LIMIT_EXCEEDED` / `MAVEN_MODULE_DUPLICATE` | mais de 50 POMs descobertos (extras ignorados em ordem de caminho)/coordenadas `groupId:artifactId` repetidas (POM posterior ignorado) |
| `JAVA_SOURCE_ROOT_NOT_FOUND` | `src/main/java` ausente em módulo não agregador ou falha ao listar |
| `JAVA_FILE_TOO_LARGE` / `JAVA_READ_ERROR` / `JAVA_PARSE_ERROR` | arquivo grande/UTF-8 inválido/sintaxe inválida; arquivo ignorado, demais seguem |
| `MIGRATION_READ_ERROR` / `MIGRATION_FILE_TOO_LARGE` | falha ao listar/ler migration ou `.sql` acima do limite |
| `CONFIG_READ_ERROR` / `CONFIG_TOO_LARGE` | falha ao ler config allowlist ou arquivo acima do limite |
| `FILE_SYMLINK_IGNORED` | symlink em `pom.xml`, fonte, migration, config ou diretório; não seguido |
| `ENDPOINT_PATH_UNRESOLVED` / `ENDPOINT_METHOD_UNRESOLVED` / `ENDPOINT_METHOD_CONFLICT` | path/método de mapping não literal ou conflito de métodos; endpoint não inventado |
| `ENTITY_TABLE_UNRESOLVED` / `ENTITY_TABLE_NOT_FOUND` | `@Table(name/schema)` não literal ou tabela ausente nas migrations |
| `CALL_AMBIGUOUS` | fallback de projeto com múltiplos candidatos; uma aresta `inferred` por candidato |
| `REPOSITORY_ENTITY_UNRESOLVED` / `REPOSITORY_TABLE_UNRESOLVED` | repositório Spring Data com entidade genérica não resolvida ou sem tabela mapeada; CRUD/data access não vinculados à tabela |
| `REPOSITORY_QUERY_UNRESOLVED` | `@Query`/`nativeQuery` não literal ou query derivada sem tabela/literal; `reads`/`writes` não emitidos |
| `EXTERNAL_URL_UNRESOLVED` / `EXTERNAL_CALL_UNRESOLVED` | cliente HTTP reconhecido com URL/config não normalizável ou mapeamento/método não suportado; nenhum `external_service` inventado |

Chamadas comuns não resolvidas (bibliotecas/JDK/externas) **não** geram diagnóstico por chamada: ficam como nó `unresolved` + aresta `calls` + contagem em cobertura. Sem diagnóstico, o artefato valida contra o schema `facts v0`.

### 2.3 Bloco aditivo `ruleFacts` (F6a)

O bloco opcional `ruleFacts` materializa em `facts v0` (ADR-0015) os sinais estruturais source-only consumidos pelas regras determinísticas `PERF-001`…`PERF-005` (ADR-0006) sem mudar `factsVersion`, `model v0` nem armazenar literais de argumentos, texto de query ou segredos de configuração. O worker Java sempre emite o objeto com as sete listas (vazias quando não há sinal); fatos TS e legados sem `ruleFacts` continuam válidos. Listas são determinísticas (ordenadas por chave/id/evidência) e cada item carrega `Evidence` do código ou configuração; `usedSymbols`/`assignedSymbols` são apenas identificadores normalizados (≤200 chars, únicos, até 64 por call site).

| Lista | Campos (além de `evidence` quando indicado) | Semântica e limites |
|---|---|---|
| `functions[]` | `functionKey`, `returnType`, `returnsCollection`, `transactional`, `readOnly`, `async` | Funções diretas não construtor (inclui métodos de interface e membros de anotação; funções sintéticas de heurística não recebem `FunctionFact`); `returnType` é o texto do tipo impresso pelo JavaParser, espaços normalizados e limitado a 240 chars; `returnsCollection` cobre arrays e `List`/`Set`/`Collection`/`Iterable`/`Queue`/`Deque`/`Stream`/`Page`/`Slice` e afins; `transactional`/`readOnly` vêm de `@Transactional` no método com fallback para o tipo (método prevalece; `readOnly` só literal booleano, default `false`); `async` reflete anotação `@Async` ou retorno `CompletableFuture`/`CompletionStage`/`Future`. |
| `loops[]` | `id`, `functionKey`, `kind`, `iteratesCollection`, `evidence` | `id = loop:<sha256(functionKey:line:column)[0:16]>`; `kind` ∈ `for`, `foreach`, `while`, `do`, `stream` (lambda em cadeia `stream()/parallelStream()`), `foreach_call` (lambda de `forEach` em coleção); `iteratesCollection` é `true` para `foreach`/`stream`/`foreach_call` e para `for`/`while`/`do` cujo corpo/condição referencia `size`/`length`/`iterator`/`hasNext`. Lambdas sem chamada de stream/forEach associada não viram laço. |
| `callSites[]` | `callerKey`, `targetKey`, `edgeKind`, `derivation`, `confidence?`, `heuristicId?`, `heuristicVersion?`, `order`, `standalone`, `blockId`, `statementIndex`, `assignedSymbols[]`, `usedSymbols[]`, `loopIds[]`, `evidence` | Um por alvo emitido em `calls`/`calls_external` (inclui `unresolved` e candidatos ambíguos; candidatos da mesma ocorrência compartilham `order`), espelhando derivação/confiança/heurística da relação (`inferred` exige `confidence`/`heuristicId`/`heuristicVersion`). `order` é sequencial por função na ordem canônica de emissão; `standalone` só é `true` quando a chamada é a expressão completa de um `ExpressionStmt` ou o inicializador/valor único de declaração/atribuição; `blockId = block:<sha256(functionKey:line:column)[0:16]>`; `statementIndex` é o índice no bloco (0 quando a chamada não é comando direto do bloco); `assignedSymbols` lista o nome atribuído (≤1 por call site); `usedSymbols` são identificadores do receptor/argumentos (nunca literais, valores ou nomes de métodos); `loopIds` contém apenas laços cujo corpo/condição contém a chamada (expressão iterável de `foreach` e inicialização de `for` não contam). |
| `associations[]` | `ownerTypeKey`, `ownerType`, `fieldName`, `targetType`, `relation`, `fetch`, `fetchExplicit`, `evidence` | Campos não estáticos anotados com `@OneToMany`/`@ManyToMany`/`@ManyToOne`/`@OneToOne`; `targetType` é o tipo textual normalizado (generic desembrulhado para o argumento, p. ex. `List<OrderItem>` → `OrderItem`); `fetch` default é `LAZY` para `OneToMany`/`ManyToMany` e `EAGER` para `ManyToOne`/`OneToOne`, sobrescrito por `fetch = FetchType.LAZY/EAGER` reconhecido (`fetchExplicit = true`); `@ElementCollection`, XML/ORM e atributos não literais não viram associação arbitrária. |
| `associationAccesses[]` | `functionKey`, `ownerTypeKey`, `associationName`, `fetch`, `loopIds[]`, `evidence` | Acesso sintático ao getter (`getX`/`isX` sem argumentos) ou ao campo (`receiver.field`) de associação quando o tipo do receptor resolve source-only para o dono; `fetch` copiado da associação; `loopIds` usa a mesma semântica de laço do call site; acessos fora de laço ficam com `loopIds` vazio. Limites: resolução por tipo declarado local/campo/parâmetro/lambda tipado ou inferido de coleção direta/`stream()` em `forEach`/`map`/`filter` etc.; cadeias de getters, tipo inferido sem declaração e acesso por nome simples sem `this` não são associados. |
| `repositoryQueries[]` | `functionKey`, `paginationKinds[]`, `joinFetch`, `entityGraph`, `evidence` | Um por método declarado em interface que estende repositório Spring Data e por método CRUD sintético de leitura (`findAll`/`findById` etc.); `paginationKinds` ⊆ `pageable`, `sort`, `page`, `slice`, `limit`, `first`, `top` (ordenado na ordem do schema) inferido de parâmetros `Pageable`/`PageRequest`/`Sort`/`Limit`, retorno `Page`/`Slice`, nome `Top`/`First` e palavras `limit`/`fetch first`/`top N` em `@Query` literal; `joinFetch` indica `join fetch` literal em `@Query`; `entityGraph` indica `@EntityGraph` no método; o texto da query nunca é copiado. |
| `config[]` | `key`, `value`, `evidence` | Apenas `key = spring.jpa.open-in-view` com `value` `"true"`/`"false"` literal (normalizado em minúsculas) lido dos arquivos de config de topo; evidência `config` na linha do valor. Chaves fora dessa allowlist booleana, valores não booleanos/placeholders e segredos são descartados antes da emissão. |

O bloco é validado pelo backend (`FactsValidator`) quanto a listas presentes, referências a nós (`functionKey`/`callerKey`/`targetKey`/`ownerTypeKey`), enums, `loopIds` existentes, unicidade/duplicidade, booleanos/strings limitadas, config allowlist/evidência `config` e `inferred` com confiança/heurística; as evidências de `ruleFacts` são registradas como evidência adapter do worker no modelo para que achados futuros as referenciem sem localização sintética.

## 3. Chaves e identidade

Chaves são determinísticas e não contêm linha/coluna, caminho absoluto, ID de banco nem relógio ([modelo-arquitetural.md](modelo-arquitetural.md) § 2). Nomes são canônicos: FQN Java com tipos aninhados em ponto (`pkg.Outer.Inner`); parâmetros de função usam a grafia normalizada pela impressão do JavaParser (`type.asString()`), com `...` para varargs e vírgula-espaço na assinatura.

| Elemento | Formato/regra |
|---|---|
| Módulo | `module:maven:<groupId ou _>:<artifactId>` e `module:frontend:<packageName ou frontend>[:<hash8>]` em colisão |
| Tipo | `type:java:<FQN>` |
| Função | `function:java:<FQN do dono>#<nome>(<tipos dos parâmetros>)`; construtor usa o nome simples do tipo; construtor compacto de record usa os componentes; membro de anotação usa `()`; funções sintéticas usam a mesma chave da função que representam (`Profile#getDisplayName()`, `AccountRepository#save(Account)`, `Summary#message()`) |
| Endpoint | `endpoint:http:<METHOD>:<path normalizado>`; `METHOD` inclui `ANY` sem restrição |
| Tabela | `table:postgres:<schema>.<nome>` (schema padrão `public`) |
| Serviço externo | `external_service:http:<origin>` (ex.: `external_service:http:https://api.example.com[:porta]`); protocolo no metadado |
| Não resolvido | `unresolved:java:<reason>:<sha256(identity)[0:16]>`; `reason` ∈ `symbol_not_found`, `ambiguous`, `dynamic`, `unsupported`; tipo usa FQN do import explícito/grafia-fonte; função usa `<receiver>#<nome>/<aridade>` (construtor `<dono>#<init>/<aridade>`); cliente externo usa `external\|<client>\|<método>\|...` |
| Relação | `edge:<kind>:<sha256(fromKey + "\n" + toKey + "\n" + kind + "\n" + discriminator)[0:24]>`; `discriminator` é `""` em `calls`, `reads`, `writes`; `calls_external` usa `client\|httpMethod\|target` (ou `client\|httpMethod\|hint` quando não resolvida) para separar ocorrências semanticamente distintas do mesmo par |

Nó `unresolved` tem `kind = "unresolved"`, `derivation = "direct"`, `metadata = {reason, hint, expectedKind}`; `expectedKind` ∈ `type`, `function`, `external_service`; `hint` é sanitizada, limitada a 200 caracteres e nunca inclui valores de argumentos/literais. Chave e evidências acumulam entre ocorrências do mesmo alvo; `qualifiedName` é o FQN/identidade quando conhecido (`null` em `dynamic`). Funções sintéticas têm `derivation = "inferred"`, `confidence`, `metadata.synthetic = true`, `generatedBy` (`lombok`, `record`, `spring-data`), `heuristicId`/`heuristicVersion` e evidência no campo/componente/declaração do repositório.

## 4. Extração e resolução

### 4.1 Módulo, tipos e funções (F2a)

- **Módulo:** DOM do `pom.xml` sem DTD/entidades externas; `artifactId` e `groupId` (fallback `parent`); descoberta multi-módulo F8a em §1/§5. Sem POM válido no snapshot, não há nó `module` nem `moduleKey` (fallback legado analisa fontes da raiz).
- **Tipos:** todos em `src/main/java`, inclusive aninhados de membro; `metadata.symbolKind` ∈ `class`, `interface`, `record`, `enum`, `annotation`; `metadata.annotations` são nomes simples ordenados. **Estereótipo:** controller (`@RestController`/`@Controller`/`*Advice`), repository, service, configuration (`@Configuration`/`@SpringBootApplication`), client (`@FeignClient`), entity (`@Entity`), job (método `@Scheduled`), listener (`@EventListener`/`@KafkaListener`/`@RabbitListener`/`@JmsListener`/`@TransactionalEventListener`/`@StreamListener`) ou unknown, nessa prioridade.
- **Funções diretas:** métodos, construtores, construtor compacto de record e membros de anotação; `ownerKey`, `signature`, `visibility`, `isStatic`, `isConstructor`, `annotations`; evidência na declaração. Acessores/constructores implícitos não são nós diretos — nascem apenas por heurística quando chamados.
- Anotações e tipos são reconhecidos por nome simples/índice do snapshot; homônimo de outra biblioteca pode ser confundido (limitação do source-only documentada no ADR-0012).

### 4.2 Endpoints Spring MVC e hierarquia/DI/entidades (F2a)

- **Endpoints:** `@GetMapping`/`@PostMapping`/`@PutMapping`/`@DeleteMapping`/`@PatchMapping`/`@RequestMapping` em método, prefixo `@RequestMapping` de classe; `value`/`path` literal (string/array) e `method = RequestMethod.X` (simples/array/qualificado). Sem `method`, `ANY`; interseção vazia → `ENDPOINT_METHOD_CONFLICT`. Path normalizado (`/` inicial, barras colapsadas, sem barra final exceto `/`). Expressão não literal não vira endpoint; array misto emite só os literais + diagnóstico. `metadata` do endpoint: `httpMethod`, `path`, `framework = "spring_mvc"`.
- **Hierarquia:** `extends`/`implements` resolvidos pelo índice de tipos (imports explícitos, mesmo pacote, aninhados do dono, wildcards não estáticos); alvo externo/ambíguo vira `unresolved` + aresta `direct`.
- **DI:** tipos gerenciados pelo Spring; campos não estáticos `@Autowired`/`@Resource`/`@Inject` ou `final` sem inicializador; construtores anotados se houver, senão único construtor explícito; ignora `@Value` (campo/parâmetro), primitivos e não nominais; `depends_on` com `mechanism = injection` (`resolved` para tipo do projeto, `direct` para `unresolved`).
- **Entidades:** `@Entity` + `@Table(name/schema)` literal → `maps_to` `direct` (`via = table_annotation`); sem nome, heurística `spring-naming-to-table` v1 (`camelCase → snake_case`, `inferred`, `medium`, `via = naming_strategy`); tabela ausente ou atributo dinâmico → diagnóstico, sem inventar tabela.
- **Tabelas:** migrations `.sql` recursivas; comentários `--`/`/* */` e strings `''` mascarados preservando offsets; `CREATE [OR REPLACE] [UNLOGGED] [TEMPORARY] TABLE [IF NOT EXISTS] [schema.]tabela`; unquoted minúsculo (PostgreSQL), quoted preservado, schema padrão `public`; `metadata = {schema, name, origin: "migration"}`; sem colunas/constraints/relacionamentos nesta fatia.

### 4.3 Resolução de chamadas (F2b)

- **Sites:** `MethodCallExpr` em métodos/construtores/compactos (inclui lambdas/anônimos inline atribuídos à função container; ignora corpos de tipos locais). `ObjectCreationExpr` só entra quando o tipo é do projeto **e** há construtor explícito/compacto modelado; `new` externo, anônimo e construtor implícito/default/canônico sem declaração não contam como `call_site` (limitação explícita; construtores implícitos não viram nós).
- **Ordem determinística por site:** (1) resolução semântica direta para função do projeto (`resolved`); (2) logging ignorado; (3) fallback por receptor do projeto + nome/aridade; (4) CRUD herdado Spring Data; (5) acessor de record; (6) acessor Lombok; (7) cliente HTTP externo/Feign; (8) `unresolved`.
- **Relação `calls`:** `function → function`; `attributes.mode` = `async` quando o alvo tem `@Async` ou retorno `CompletableFuture`/`CompletionStage`/`Future`, senão `sync`; `attributes.dispatch` = `direct` (classe concreta), `interface` (alvo declarado em interface do projeto) ou `proxy` (método sintético de repositório Spring Data). Evidência no call site; múltiplas chamadas da mesma função ao mesmo alvo acumulam evidências na mesma aresta.
- **Fallback (`project-receiver-fallback` v1):** quando a resolução direta falha mas o receptor é tipo do projeto, candidatos são funções/construtores **declarados não sintéticos** do receptor e seus ancestrais de projeto com mesmo nome e aridade (ou varargs). 1 candidato → `inferred` `medium`; >1 → uma aresta `inferred` `low` por candidato + `CALL_AMBIGUOUS`; 0 → segue para as demais heurísticas/`unresolved`.
- **Ambiguidade:** nunca escolhe um candidato em silêncio (modelo § 4); todas as candidatas ficam visíveis com a mesma evidência e contagem de site uma única vez (`calls_ambiguous_sites`).
- **Não resolvido:** sem alvo do projeto/heurística, cria nó `unresolved` (`expectedKind = "function"`) + aresta `calls` `direct` com `attributes.mode = sync`; `reason = symbol_not_found` quando o receptor é conhecido e `dynamic` quando não; identidade `<receiver>#<nome>/<aridade>`; cobertura em `calls_unresolved`/por motivo. Não gera diagnóstico por chamada.
- **`reads`/`writes`:** `function (repositório) → table`; `attributes.operation` ∈ `select`/`insert`/`update`/`delete`/`any`; `attributes.via` ∈ `jpa_method` (CRUD herdado sintético), `derived_query` (nome derivado), `query` (`@Query` não nativo) e `native` (`nativeQuery = true`). `@Modifying`/palavra-chave SQL decidem leitura/escrita; texto da query nunca é armazenado. `reads`/`writes` contam relações emitidas.

### 4.4 Heurísticas versionadas

| `heuristicId` | v | Confiança | Disparo e efeito |
|---|---|---:|---|
| `lombok-accessor` | 1 | `high` | Tipo com `@Getter`/`@Setter`/`@Data`/`@Value` (ou anotação no campo; `AccessLevel.NONE` desliga) e chamada `getX`/`isX`/`setX` sem método declarado. Getter `getX` (ou `isX` para `boolean` primitivo, preservando componente que já começa com `isX`); setter `setX(tipo)`. Cria função sintética no dono (`generatedBy = lombok`) e aresta `calls` `inferred`; método declarado sempre vence. `@Accessors` fluente não é suportado. |
| `record-accessor` | 1 | `high` | Chamada `<componente>()` sem argumentos em `record` do projeto sem método declarado; cria função sintética `<componente>()` (`generatedBy = record`) e `calls` `inferred`. |
| `spring-data-crud` | 1 | `high` | Interface do projeto que estende diretamente `JpaRepository`, `CrudRepository`, `ListCrudRepository` ou `PagingAndSortingRepository` com genéricos `<Entidade, ID>` resolvidos para tipo do projeto. Métodos suportados por nome+aridade: `save`/`saveAndFlush` (Entidade → writes `any`), `saveAll`/`saveAllAndFlush` (`Iterable<Entidade>` → writes `any`), `findById`/`getReferenceById`/`getOne`/`getById`/`existsById` (ID → reads `select`), `findAll()`/`count()` (→ reads `select`), `findAllById(Iterable<ID>)` (reads `select`), `deleteById` (ID → writes `delete`), `delete` (Entidade → writes `delete`), `deleteAll()`/`deleteAllInBatch()` (writes `delete`), `deleteAll(Iterable<Entidade>)`/`deleteInBatch(Iterable<Entidade>)`/`deleteAllById(Iterable<ID>)`/`deleteAllByIdInBatch(Iterable<ID>)` (writes `delete`). Sobrecargas `findAll(Sort/Pageable)` fora do conjunto. Cria função sintética `<Repo>#<método>(<params>)` (`generatedBy = spring-data`), aresta `calls` `inferred` `high` com `dispatch = proxy` e, se a entidade tem tabela, `reads`/`writes` `inferred` `high` via `jpa_method`; sem tabela → `REPOSITORY_TABLE_UNRESOLVED` (uma vez por repositório). |
| `spring-data-query-method` | 1 | `medium` | Método declarado em repositório com nome derivado (prefixos `find/read/get/query/search/stream/exists/count/delete/remove` contendo `By`) ou `@Query`/`@Modifying`. Nome derivado → `reads`/`select` ou `writes`/`delete` via `derived_query`. `@Query` literal → primeira palavra define `select`/`insert`/`update`/`delete` (senão `any`; `@Modifying` força escrita); `nativeQuery` literal booleano escolhe `native`/`query`. `reads`/`writes` `inferred` `medium`; query dinâmica/não literal ou entidade sem tabela → diagnóstico, sem relação. |
| `logging-ignored` | 1 | (sem aresta) | Métodos `trace/debug/info/warn/error/is*Enabled/getLogger` em receptor de tipo `Logger`/`Log`, `LoggerFactory.getLogger`, ou campo/expressão `log`/`logger` em tipo com `@Slf4j`/`@Log4j2`/`@CommonsLog`/`@JBossLog`. Não cria nó/aresta `unresolved`; conta em `calls_ignored_logging` e `calls_by_heuristic.logging-ignored`. |
| `http-client-pattern` | 1 | `medium` | Clientes HTTP reconhecidos: `RestTemplate` (`getForObject/getForEntity/headForHeaders/postForObject/postForEntity/postForLocation/put/delete/patchForObject/optionsForAllow/exchange` com URL no 1º argumento; método pelo nome ou `HttpMethod.*`), `RestClient`/`WebClient` (cadeia de requisição com verbo `get/post/put/delete/patch/head/options` ou `method(HttpMethod.X)` + `uri(...)` opcional, base vinda de campo/`@Value` allowlist/inicializador `.baseUrl(...)`/`create(...)` ou absoluta) e `@FeignClient` (URL na anotação; método/path literal simples em `@GetMapping` etc. ou `@RequestMapping`). URL literal/constante/campo `@Value`/placeholder allowlist resolve `external_service` (origem + path sem query/userinfo/fragment) + `calls_external` `inferred`; cadeia de requisição conta como um site (calls auxiliares da cadeia consumidos). URL/método/mapeamento dinâmico ou base ausente → `calls_external` `direct` para `unresolved` (`expectedKind = external_service`) + `EXTERNAL_URL_UNRESOLVED`/`EXTERNAL_CALL_UNRESOLVED`; nunca inventa serviço. |
| `spring-naming-to-table` | 1 | `medium` | Já descrita em §4.2 (`maps_to` inferido por camelCase→snake_case). |

### 4.5 Config allowlist e URLs externas

- **Allowlist estreita:** somente chaves cujo segmento final (após o último `.`) normalizado (minúsculas, sem `-`/`_`) **termina** em `baseurl` ou `baseuri` (ex.: `payments.base-url`, `payments.baseUrl`, `payments.base_uri`, `mp.api-base-url`) alimentam `ConfigValue`/URLs; desde F6a, a chave booleana exata `spring.jpa.open-in-view` também é lida e emitida apenas em `ruleFacts.config` (`true`/`false`). Outras chaves são descartadas ainda na leitura e nunca aparecem em logs, fatos ou diagnósticos. `.env` não é lido.
- **Leitura:** `application.properties` (pares `chave=valor`/`chave: valor`) e `application*.yml`/`yaml` de topo de `src/main/resources` em YAML de mapeamento escalar simples (comentários `#`/`---`, pares aninhados por indentação; listas/placeholders `${...}` ignorados); teto 1 MiB; UTF-8; symlink ignorado. Arquivos são lidos em ordem lexical e chaves duplicadas usam a última ocorrência.
- **Sanitização:** URL base aceita somente `http`/`https`; rejeita userinfo, query, fragment e host ausente; normaliza esquema/host minúsculos, porta padrão omitida, path com barras colapsadas e sem barra final; guarda `origem + path`. A evidência (`sourceType = config`) acompanha o nó/aresta externa e aponta a linha do valor (sem copiar o valor para diagnósticos). Unit/segurança: valores de chave fora da allowlist ou URL com query/userinfo/fragment nunca aparecem no JSON.

### 4.6 Fora da F2b

Correlação, modelo canônico, `Coverage` do modelo, fluxos DAG, persistência/PostgreSQL e API (F2c/F2d); worker TypeScript/React (F5a, §7), correlação multi-fatos, vínculo `httpCalls → endpoint` e fluxos `e2e` (F5b); motor de regras, achados e UI (F6b/F6c — `ruleFacts` é apenas o bloco de fatos de entrada §2.3); IA (F7); UI (F4). O contrato `facts v0` aceita evolução aditiva compatível; quebra exige nova versão e ADR. A avaliação da ressalva do ADR-0012 está na [análise F2b](../analises/2026-12-19-cobertura-f2b.md).

## 5. Segurança e limites

O snapshot é dado não confiável: o worker não faz rede, não executa código/build do projeto, não lê `.env`/segredos, rejeita DTD/XXE no POM, mascara SQL, ignora symlinks e limita texto a 1 MiB. O SymbolSolver usa somente fontes do snapshot + JRE (sem jars do projeto). Config só entra pela allowlist de URL base e pelo booleano `spring.jpa.open-in-view`; valores fora da allowlist são descartados antes de qualquer emissão; URLs externas perdem userinfo/query/fragment e configurações com query/userinfo/fragment são rejeitadas; `hints` de diagnóstico nunca incluem literais/argumentos de chamada. `ruleFacts` nunca copia literais de argumentos, texto de query ou segredos: `usedSymbols`/`assignedSymbols` são só identificadores, `joinFetch`/`paginationKinds` são booleanos/enums derivados e `config` só carrega a chave booleana permitida. Nenhum trecho de código é copiado para logs ou para o repositório; o threat model completo está em [seguranca.md](../qualidade/seguranca.md).

## 6. Testes críticos

O gate roda `cd workers/java && ./mvnw verify` (JUnit 5 + JaCoCo ≥ 75% de linhas) e o smoke do fat jar via `scripts/check-worker-java.sh`. Fixtures sintéticos versionados ficam em `workers/java/src/test/resources/fixtures/`; a Editalux local é usada apenas em verificação manual read-only com agregados.

- `FactsExtractorTest`, `NegativeExtractionTest`, `PomAndXmlSafetyTest`, `SecurityLimitsTest`, `WorkerCliTest`: contrato `facts v0`/`coverage`, determinismo, extração estrutural F2a, casos negativos, XML/SQL/symlink/limites e CLI.
- `ResolutionDemoTest`: fixture `resolution-demo` cobrindo as sete heurísticas, ambiguidade/`unresolved`, `reads`/`writes`, clientes HTTP/Feign (literal, config allowlist, dinâmico), `@Async`, evidência code/config, cobertura e segredos fora do JSON.
- `RuleFactsDemoTest`: fixture dedicado `rule-facts-demo` + golden `golden/rule-facts-demo.ruleFacts.json`, cobrindo `functions` (retorno/coleção/transacional/readOnly/async, método × tipo), `loops` (seis kinds e `iteratesCollection`), `callSites` (ordem, standalone, assigned/used symbols, loops, externos, ausência de literais/segredos), associações JPA (defaults LAZY/EAGER, explícito, generic desembrulhado, acesso em laço e fora dele), `repositoryQueries` (paginação/`join fetch`/`@EntityGraph`), `config` (`open-in-view`) e casos negativos de schema.
- `MonorepoTest`: fixture `monorepo-demo` (agregador + módulos `core`/`web` em `backend/`) cobre descoberta de POMs aninhados, `moduleKey` por módulo, resolução de chamada cross-module, migrations/config com paths relativos ao snapshot e determinismo.
- `ConfigAndExternalUrlsTest`: allowlist YAML/properties, sanitização/rejeição de URLs, `open-in-view` booleano sem vazar outras chaves/segredos, limites/symlink/UTF-8 de config e métricas do `CoverageTracker`.
- `SchemaValidatorTest` e `ExtractSupportTest`: validação negativa/positiva do schema incluindo `coverage`, e utilitários de chave/span/sanitização/path.

## 7. Worker TypeScript/React (F5a)

O worker TypeScript é um processo Node 24 standalone em `workers/ts/` (pacote próprio, `package-lock.json`, `typescript` **5.7.3** pinado como única dependência de runtime) invocado pelo orquestrador como subprocesso (runner/orquestração multi-fatos entram na F5b). Ele usa o **TypeScript Compiler API como biblioteca**, com o `tsconfig` real do snapshot, e é **source-only**: não executa `tsc`/`npm`/build/script do repositório, não faz rede, não lê `.env`/segredos e não correlaciona. O ambiente sanitizado, timeout, memória e cancelamento são responsabilidade do orquestrador; o worker também limita o que lê por conta própria.

### 7.1 Fronteira, descoberta e segurança

- **CLI:** `node workers/ts/dist/cli.js --root <snapshot> --output <facts.json>` (também `--help`).
  - Saída `0`: sucesso; stdout vazio; `facts.json` em UTF-8, JSON indentado 2 espaços terminado em `\n`.
  - Saída `1`: falha operacional (raiz inexistente/não-diretório, falha ao escrever/renomear); mensagem curta em stderr, sem stack trace, sem tocar `--output` existente. A escrita usa temporário no mesmo diretório + `rename` atômico (temporário removido em falha).
  - Saída `2`: uso inválido (argumento ausente/desconhecido/duplicado/valor faltando); uso em stderr.
- **Raízes dos workspaces (F8a):** descobre `tsconfig.json` (regular ou symlink, que vira `TSCONFIG_INVALID`) em qualquer profundidade até **12**, ignorando `node_modules`, `.git`, `dist`, `build`, `coverage`, `out`, `.next`, `.turbo`, `data`, `test`, `tests`, `__tests__`, `fixtures`, `__fixtures__`, `e2e` e `playwright`; mantém apenas workspaces-folha (um `tsconfig` ancestral é ignorado quando existe workspace descendente, o que preserva `frontend/tsconfig.json` sobre a raiz), com teto de **20** workspaces (`FRONTEND_WORKSPACE_LIMIT_EXCEEDED`) e **20.000** entradas de descoberta (`FRONTEND_DISCOVERY_LIMIT_EXCEEDED`). Sem `tsconfig.json` → fatos sem nós/relações/chamadas e diagnóstico `TSCONFIG_NOT_FOUND` (saída 0). JSON inválido, tsconfig symlink/ilegível ou workspace inválido → `TSCONFIG_INVALID` e fatos vazios daquele workspace; workspaces válidos seguem sendo analisados. Cada workspace é analisado isoladamente com seu próprio programa/config; os fatos são agregados deterministicamente (nós/arestas por chave, HTTP calls por ordenação canônica, cobertura somada).
- **`tsconfig` seguro:** JSON lido com `ts.parseConfigFileTextToJson`; `extends` **não** é resolvido (diagnóstico `TSCONFIG_EXTENDS_UNSUPPORTED`, opções locais seguem); `plugins` são ignorados; `baseUrl`, `paths`, `include`, `exclude` e `files` que escapem do workspace (inclusive absolutos/`\`) são rejeitados com `TSCONFIG_PATH_ESCAPE` (paths/aliases inválidos removidos). `compilerOptions`/listas/opções inválidas geram `TSCONFIG_INVALID`; `types`/`typeRoots` são esvaziados, `allowJs`/`checkJs` ficam falsos e `noEmit`/`declaration`/`sourceMap` são forçados.
- **Descoberta de fontes:** respeita `files`/`include`/`exclude` do `tsconfig` (padrão `**/*` quando não há `files`/`include`), restrita ao workspace, em ordem lexical estável; ignora diretórios `node_modules`, `.git`, `dist`, `build`, `coverage`, arquivos `.d.ts` e testes (`*.test.ts(x)`, `*.spec.ts(x)`, `__tests__`, `__mocks__`), symlinks, não-regulares e arquivos > **1 MiB**; teto de **5.000** arquivos. Symlink encontrado na árvore gera `FRONTEND_FILE_SYMLINK_IGNORED`; arquivo grande `FRONTEND_FILE_TOO_LARGE`; falha/UTF-8 inválido `FRONTEND_FILE_READ_ERROR`; excesso `FRONTEND_FILE_LIMIT_EXCEEDED`. `files` explícito ausente gera `FRONTEND_FILE_READ_ERROR`.
- **Host de compilação:** só lê arquivos válidos selecionados dentro do workspace e bibliotecas padrão do pacote `typescript` do próprio worker; nega `node_modules`/diretórios ignorados/fora/symlinks e nunca abre `tsconfig`/plugins/pacotes do snapshot. Erros de sintaxe por arquivo (`program.getSyntacticDiagnostics`) viram `FRONTEND_PARSE_ERROR` (até 20 por arquivo) e o arquivo é ignorado na extração; erros semânticos de módulos/tipos externos ausentes (ex.: `react`, `react-router-dom`, `axios`, `@types`) são esperados no source-only e **não** viram diagnósticos nem falham o worker.
- **Determinismo:** sem relógio/aleatório/rede; nós ordenados por `key`, relações por `key`, `httpCalls` por `(callerKey, httpMethod, url, urlKind, evidência)`, diagnósticos por `(code, path, linha, coluna, mensagem)`; evidências deduplicadas/ordenadas; mesmas entradas + versão = mesmos bytes.

### 7.2 Artefato de fatos TS

`factsVersion = "v0"`, `workerId = "ts-analyzer"`, `workerVersion = "0.1.0"`, `language = "typescript"`, `nodes[]`, `edges[]`, `httpCalls[]`, `diagnostics[]` e `coverage.metrics` (objeto de inteiros, nunca percentuais). O worker **não** emite aresta `http_calls`: emite `HttpCallFact` e a correlação cria a relação `http_calls`, o nó `unresolved` e os diagnósticos de vínculo ([correlacao.md §5](correlacao.md#5-vínculo-http-http-call-binding-v1)). Não há nós `type`/`endpoint`/`table`/`external_service` no worker TS; o foco é UI/TS.

| Métrica (`coverage.metrics`) | Definição |
|---|---|
| `files_discovered`, `files_parsed` | arquivos selecionados pelo `tsconfig` após filtros / arquivos lidos sem erro de sintaxe e usados na extração |
| `ui_components` | nós `ui_component` emitidos |
| `functions`, `hooks` | nós `function` emitidos (inclui hooks) / subconjunto com `metadata.kind = "hook"` |
| `renders` | relações `renders` distintas emitidas (pares `from → to` deduplicados) |
| `http_calls`, `http_calls_literal`, `http_calls_template`, `http_calls_dynamic` | total de `httpCalls` / decomposição por `urlKind` |
| `routes` | componentes com `metadata.route` literal preenchido |

### 7.3 Nós, chaves e metadados

- **Módulo:** `module:frontend:<packageName|frontend>` (nome do `package.json` do workspace quando válido e `≤200` chars em `[A-Za-z0-9@._/-]`; senão `frontend`), `kind=module`, `language=typescript`, `derivation=direct`; `metadata={name, path, derivationSource}` (`path` = diretório relativo do workspace no snapshot: `.`, `frontend`, `apps/web` etc.; `derivationSource=frontend_package|derived`); evidência `manifest` na linha `"name"` do `package.json` (ou linha 1 do `tsconfig.json` no fallback). Em múltiplos workspaces, nomes de módulo colidem de forma determinística recebendo sufixo `:<sha256(workspaceSnapshotRel)[0:8]>`. `moduleKey` dos demais nós = essa chave.
- **Componentes e funções de topo:** considera `FunctionDeclaration` com corpo e `const`/`let` com inicializador `ArrowFunction`/`FunctionExpression` nomeado no topo do arquivo (declarações sem corpo/overloads e funções anônimas ignoradas; duplicata de chave no mesmo arquivo → `FRONTEND_DECLARATION_DUPLICATED`).
  - **`ui_component`:** nome começa com maiúscula (`^[A-Z]`), não é hook, e o corpo retorna expressão/`ReturnStatement` contendo JSX fora de funções aninhadas (inclui `JsxElement`, `JsxSelfClosingElement`, `JsxFragment`; helpers com nome maiúsculo sem JSX continuam `function`). Chave `ui_component:ts:<pathRelativoSnapshot>#<nome>`; `qualifiedName="<path>#<nome>"`; `language=typescript`; `derivation=direct`; `metadata={path, exportName, propsType?, route?}` (`propsType` = texto do tipo do 1º parâmetro quando presente, normalizado e ≤120 chars); evidência `code` no identificador de declaração.
  - **`function`:** demais funções nomeadas de topo; hooks (`^use[A-Z]`) recebem `metadata.kind="hook"`, as outras `metadata.kind="function"`; `metadata={kind, path}`; chave `function:ts:<pathRelativoSnapshot>#<nome>`, mesmo `qualifiedName`/evidência. Componentes **não** são duplicados como `function`.
  - **Rotas (`metadata.route`):** detectadas apenas com `path` literal em `<Route path="..." element={<Comp/>} component={Comp}/>` ou em objetos `{path, element/Component/component}` dentro de `createBrowserRouter`/`createHashRouter`/`createMemoryRouter`/`useRoutes`, resolvendo o componente do projeto via checker; se o mesmo componente tiver múltiplos paths, guarda o primeiro em ordem lexical; path dinâmico gera `ROUTE_PATH_DYNAMIC` e não preenche metadado. Resultado final precisa começar com `/`.
- **`renders`:** relação `ui_component → ui_component` emitida quando um JSX do corpo do componente resolve, pelo TypeChecker (incluindo imports/aliases/paths internos), para outro componente do projeto; tags nativas, componentes externos/imports não resolvidos e JSX em funções não-componentes são ignorados. `key = edge:renders:<sha256(fromKey + "\n" + toKey + "\nrenders\n")[0:24]>`, `discriminator=""`, `derivation="resolved"`, `attributes={}`, evidências nos `tagName` das ocorrências (deduplicadas/ordenadas). Sem nós `unresolved` de render nesta fatia.
- **`httpCalls[]` (fatos, sem aresta):** detectados quando a chamada pertence a um componente/função de topo (chamada fora de função nomeada → `HTTP_CALL_OUTSIDE_FUNCTION` e ignorada) e o cliente é reconhecido:
  - `fetch(...)`, `window.fetch(...)`, `globalThis.fetch(...)`; método `GET` por padrão, ou `method` literal `GET/POST/PUT/DELETE/PATCH` em objeto de opções (segundo argumento); opções não literais ou método dinâmico → `httpMethod="REQUEST"` + `HTTP_CALL_METHOD_DYNAMIC`.
  - `axios` importado (`import axios from 'axios'`, namespace/alias) e instâncias `axios.create(...)` (inclusive `const api = axios.create(...)` importado de módulo local resolvido, aliases) com métodos `.get/.post/.put/.delete/.patch` (método pelo nome) ou chamada direta `axios(...)`/`api(...)` (URL no 1º argumento ou objeto `{url, method}`, método default `GET`); fallback convencional para identificador `api`/`axios` sem símbolo resolvido.
  - **URL:** literal/template/expressão `+` com partes estáticas → path normalizado (`query`/`fragmento` removidos, prefixo `/` em URLs relativas, barras repetidas colapsadas em relativas, cada expressão dinâmica vira `{}`), `urlKind="literal"` quando sem partes dinâmicas ou `"template"` quando há `{}`; sem parte estática aproveitável ou expressão não decomponível → `url="<dynamic>"`, `urlKind="dynamic"` + `HTTP_CALL_DYNAMIC_URL`. `rawExpression` **não** é emitido (evita copiar literais/segredos). URL vazia/placeholder puro também vira `dynamic`.
  - `callerKey` = componente/função de topo que contém a chamada (callbacks/funções aninhadas herdam o dono); evidência `code` na expressão completa da chamada; cada call site gera um item, sem deduplicação entre sites distintos.

### 7.4 Catálogo de diagnósticos TS

`severity` é sempre `warning` (diagnóstico de limite/ignorado; não falha a execução):

| Código | Gatilho |
|---|---|
| `TSCONFIG_NOT_FOUND` | nenhum `tsconfig.json` de workspace encontrado no snapshot; fatos vazios. |
| `TSCONFIG_INVALID` | JSON inválido, tsconfig symlink/ilegível, `compilerOptions`/lista/opção inválida; em JSON inválido/ilegível/symlink o workspace fica sem fatos; opções/listas inválidas são diagnosticadas e sanitizadas/ignoradas. |
| `FRONTEND_WORKSPACE_LIMIT_EXCEEDED` / `FRONTEND_DISCOVERY_LIMIT_EXCEEDED` | mais de 20 workspaces-folha ou mais de 20.000 entradas na descoberta; extras ignorados deterministicamente. |
| `TSCONFIG_EXTENDS_UNSUPPORTED` | `extends` presente; ignorado no modo source-only e opções locais seguem. |
| `TSCONFIG_PATH_ESCAPE` | `baseUrl`, alias de `paths` ou padrão/arquivo absoluto ou de `include`/`exclude`/`files` fora do workspace do frontend; item ignorado. |
| `FRONTEND_FILE_SYMLINK_IGNORED` | symlink encontrado na árvore do workspace; não seguido. |
| `FRONTEND_FILE_TOO_LARGE` | arquivo > 1 MiB; não lido. |
| `FRONTEND_FILE_READ_ERROR` | falha de leitura/UTF-8 inválido, falha ao listar a raiz ou arquivo explícito de `files` ausente; ignorado. |
| `FRONTEND_FILE_LIMIT_EXCEEDED` | mais de 5.000 arquivos candidatos; excedentes ignorados deterministicamente. |
| `FRONTEND_PARSE_ERROR` | erro de sintaxe TypeScript no arquivo (até 20 diagnósticos); arquivo não extraído. |
| `FRONTEND_DECLARATION_DUPLICATED` | chave de componente/função de topo duplicada no mesmo arquivo; duplicata ignorada. |
| `HTTP_CALL_DYNAMIC_URL` | chamada HTTP suportada com URL dinâmica; fato emitido com `urlKind=dynamic`. |
| `HTTP_CALL_METHOD_DYNAMIC` | opções de chamada não literais ou método não reconhecido; fato com `httpMethod=REQUEST`. |
| `HTTP_CALL_OUTSIDE_FUNCTION` | chamada HTTP suportada fora de componente/função nomeada de topo; sem fato. |
| `ROUTE_PATH_DYNAMIC` | `<Route>`/config de rota com componente do projeto e `path` não literal; sem `metadata.route`. |

### 7.5 Limites do worker TS e contrato consumidor

O worker TS **não** faz correlação multi-fatos, vínculo `httpCalls → endpoint`, fluxos `e2e` nem projeções/UI: esses contratos pertencem a [correlacao.md](correlacao.md) e [visualizacao.md](visualizacao.md), e o orquestrador os executa no backend. O worker não emite grafo completo de `calls`/`depends_on`/`extends`/`implements` entre funções/tipos TS (só `renders` e `httpCalls`), não suporta `extends` de tsconfig/plugins/node_modules do snapshot e, desde F8a, analisa múltiplos workspaces isoladamente — imports que atravessam workspaces não são resolvidos nesta versão. `facts v0` não muda nesta fase.

### 7.6 Testes críticos e gate

`./scripts/check-worker-ts.sh` (usado pelo gate local e pelo job `backend` do CI) instala dependências se preciso (`npm ci`), roda `npm run build`, `npm test` e smoke do CLI no fixture `workers/ts/fixtures/app-snapshot` (duas execuções `cmp` byte-a-byte + falha de raiz sem output), exigindo **≥75% de linhas** na cobertura nativa do Node (`--experimental-test-coverage --test-coverage-lines=75`, excluindo testes). Fixture sintético e golden ficam em `workers/ts/fixtures/` (`app-snapshot/frontend/...`, `golden/app-facts.json`).

- `golden.test.ts`: fixture positivo determinístico byte-a-byte e validado contra o schema `facts v0` (nós `module`/`ui_component`/`function`, hook, `renders`, `httpCalls` literal/template/dynamic, rota literal, diagnóstico dinâmico, cobertura, ausência de testes/`.d.ts`/helpers não-HTTP).
- `extraction.test.ts`: fallback de tsconfig na raiz, renders com evidências acumuladas e JSX externo/minúsculo ignorado, rotas JSX/config/dinâmica, clientes fetch/axios/api com métodos/templates/dinâmicos/fora de função, parse error e `paths` internos; F8a cobre múltiplos workspaces-folha, paths relativos/módulos por workspace, colisão de nome com sufixo determinístico, workspace inválido não bloqueante e teto de 20 workspaces.
- `safety.test.ts`: sem tsconfig/JSON inválido, `extends` ignorado, `paths`/`baseUrl`/padrões que escapam, `include`/`exclude`/`files`, symlink/arquivo >1 MiB/UTF-8 inválido sem vazar segredo, tsconfig symlink.
- `cli.test.ts`: `--help`/argumentos inválidos (0/2), raiz inexistente (1), escrita atômica/determinística e preservação da saída existente em falha de escrita.
