---
status: ativo
dono: arquitetura
atualizado: 2026-12-19
revisar_quando: um extrator, chave, heurística, limite, diagnóstico ou campo de fatos mudar; nova versão de schema ou de worker
---

# Arquitetura — Analisadores (worker Java/Spring)

Dono único do **contrato de extração do worker Java/Spring** e da emissão de **fatos**. A forma executável é o JSON Schema [`contracts/schemas/facts/v0/facts.schema.json`](../../contracts/schemas/facts/v0/facts.schema.json); se doc e schema divergirem, o schema vence e este doc é corrigido. A semântica do modelo canônico, das relações e dos fluxos mora em [modelo-arquitetural.md](modelo-arquitetural.md); a decisão de parser e a ressalva de cobertura, em [ADR-0012](../adr/0012-parser-java-e-contrato-de-fatos.md). Status de implementação só em [estado.md](../estado.md).

## 1. Fronteira e entrada

O worker Java é um processo standalone (Maven próprio em `workers/java/`, Java 21, fat jar) invocado pelo orquestrador como subprocesso. Nesta fatia (**F2a**) ele faz extração **estrutural** source-only: não resolve chamadas, não correlaciona, não persiste, não lê configuração do servidor e **não executa** build, Maven, script, hook ou annotation processor do snapshot. O ambiente sanitizado, timeout e teto de memória são responsabilidade do orquestrador (F2c/F3).

- **Layout reconhecido:** `pom.xml` na raiz (um módulo Maven), fontes em `src/main/java`, migrations em `src/main/resources/db/migration/**/*.sql`. Outros diretórios (testes, `target`, `node_modules`, `.git`) não são lidos.
- **Limites:** symlinks não são seguidos e viram diagnóstico; arquivo de texto acima de 1 MiB (`ExtractionLimits.MAX_TEXT_FILE_BYTES`) é ignorado com diagnóstico antes de ler/parsear; UTF-8 inválido também é diagnosticado e ignorado.
- **CLI:** `java -jar mirante-java-worker.jar --root <snapshot> --output <facts.json>` (também `--help`).
  - Saída `0`: sucesso; stdout vazio; arquivo escrito em UTF-8, JSON compacto terminado em `\n`.
  - Saída `1`: falha operacional (raiz inexistente/não-diretório, falha de escrita); mensagem curta em stderr, sem stack trace, sem tocar `--output`.
  - Saída `2`: uso inválido (argumento ausente/desconhecido/duplicado, caminho inválido); imprime uso em stderr.
  - **Escrita atômica:** cria diretórios-pai, escreve temporário no mesmo diretório do destino e move com `ATOMIC_MOVE` + `REPLACE_EXISTING` (fallback para move com replace se o FS não suportar); em falha o temporário é removido e um output existente permanece intacto.
- **Determinismo:** sem relógio, aleatoriedade ou rede. Nós, relações e diagnósticos são ordenados por chave/código; listas e mapas (`metadata`, `attributes`, `details`) têm ordem canônica; a mesma entrada com a mesma versão produz os mesmos bytes.

## 2. Artefato de fatos v0

O worker emite um `FactsArtifact` com `factsVersion = "v0"`, `workerId = "java-analyzer"`, `workerVersion = "0.1.0"`, `language = "java"`, `nodes[]`, `edges[]`, `httpCalls[]` (vazio no Java), `diagnostics[]`. Campos nulos são omitidos; a validação contra o schema faz parte dos testes.

- **Evidência** é embutida no nó/relação (`path` relativo ao snapshot com `/`, sem `..` nem barra inicial; `startLine`/`startCol`/`endLine`/`endCol` 1-based inclusivos; `sourceType` `code`/`migration`/`manifest`). `@Entity` etc. usam spans do JavaParser; tabelas usam o trecho do `CREATE TABLE`; módulo usa a tag `<artifactId>` do POM.
- **Derivação** em F2a: `direct` (sintaxe/anotação por nome simples/DDL), `resolved` (referência de tipo resolvida pelo índice de tipos do snapshot) e `inferred` (apenas a heurística de nomenclatura de tabela). Não há `observed_runtime` nem aresta `http_calls` (nasce na correlação).
- **Relações emitidas em F2a:** `depends_on` (DI, `attributes.mechanism = "injection"`), `extends`, `implements`, `handled_by` (endpoint → função handler), `maps_to` (entidade → tabela). Chamadas (`calls`, `reads`, `writes`, `calls_external`) ficam para F2b; `renders`/`http_calls` para F5/F2c.
- **Cobertura não mora no worker:** `Coverage` é calculada na correlação (F2c) a partir dos fatos e diagnósticos.

### Catálogo de diagnósticos (F2a)

`severity` é diagnóstico (`warning`), não erro de execução; `details` é objeto ordenado e pode conter dicas sanitizadas (sem blocos de código, limitadas a 160/200 caracteres).

| Código | Gatilho |
|---|---|
| `POM_NOT_FOUND` | `pom.xml` ausente na raiz; módulo não é emitido e `moduleKey` fica nulo |
| `POM_TOO_LARGE` | `pom.xml` acima do limite de bytes |
| `POM_INVALID` | XML malformado, DTD/entidade externa rejeitada, sem `artifactId` ou falha de leitura |
| `JAVA_SOURCE_ROOT_NOT_FOUND` | `src/main/java` ausente ou falha ao listar |
| `JAVA_FILE_TOO_LARGE` | arquivo `.java` acima do limite; não é parseado |
| `JAVA_READ_ERROR` | falha de leitura/decodificação UTF-8 do arquivo `.java` |
| `JAVA_PARSE_ERROR` | JavaParser rejeitou o arquivo; arquivo ignorado, demais seguem |
| `MIGRATION_READ_ERROR` | falha ao listar ou ler migration |
| `MIGRATION_FILE_TOO_LARGE` | `.sql` acima do limite; ignorado |
| `FILE_SYMLINK_IGNORED` | symlink em `pom.xml`, fonte, migration ou diretório de migrations; não seguido |
| `ENDPOINT_PATH_UNRESOLVED` | path de mapping não literal (constante/expressão); o trecho não gera endpoint |
| `ENDPOINT_METHOD_UNRESOLVED` | `method` de `@RequestMapping` não literal/fora de `RequestMethod.*`; endpoint não emitido |
| `ENDPOINT_METHOD_CONFLICT` | interseção vazia entre método HTTP do mapping de classe e do método |
| `ENTITY_TABLE_UNRESOLVED` | `name`/`schema` de `@Table` não literal; entidade não é vinculada |
| `ENTITY_TABLE_NOT_FOUND` | tabela da entidade (anotação ou heurística) ausente nas migrations |

## 3. Chaves e identidade

Chaves são determinísticas e não contêm linha/coluna, caminho absoluto, ID de banco nem relógio ([modelo-arquitetural.md](modelo-arquitetural.md) § 2). Nomes são canônicos: FQN Java com tipos aninhados em ponto (`pkg.Outer.Inner`); parâmetros de função usam a grafia normalizada pela impressão do JavaParser (`type.asString()`), com `...` para varargs e vírgula-espaço na assinatura.

| Elemento | Formato/regra |
|---|---|
| Módulo | `module:maven:<groupId ou _>:<artifactId>` |
| Tipo | `type:java:<FQN>` (inclui tipos aninhados de membro) |
| Função | `function:java:<FQN do dono>#<nome>(<tipos dos parâmetros>)`; construtor usa o nome simples do tipo; construtor compacto de record usa os componentes; membro de anotação usa `()` |
| Endpoint | `endpoint:http:<METHOD>:<path normalizado>`; `METHOD` inclui `ANY` quando `@RequestMapping` não restringe método |
| Tabela | `table:postgres:<schema>.<nome>` (schema padrão `public`) |
| Não resolvido | `unresolved:java:<reason>:<sha256(identity)[0:16]>`; `reason` ∈ `symbol_not_found`, `ambiguous`; `identity` é o FQN do import explícito quando existe, senão a grafia-fonte; para ambíguos inclui os candidatos ordenados |
| Relação | `edge:<kind>:<sha256(fromKey + "\n" + toKey + "\n" + kind + "\n" + discriminator)[0:24]>`; `discriminator` é `""` em F2a |

Nó `unresolved` tem `kind = "unresolved"`, `name` igual ao nome simples do tipo, `qualifiedName` igual ao FQN do import explícito quando conhecido, `derivation = "direct"` e `metadata = {reason, hint, expectedKind: "type"}`; `hint` é a grafia do tipo (com genéricos), sanitizada e limitada a 200 caracteres. Quando o mesmo não resolvido aparece em vários pontos, a chave é a mesma e as evidências são acumuladas.

## 4. Extração estrutural

### 4.1 Módulo, tipos e funções

- **Módulo:** DOM do `pom.xml` com `disallow-doctype-decl`, entidades externas e DTD desligados; lê `artifactId` e `groupId` do projeto (fallback para o `parent`). Sem POM válido, não há nó `module` nem `moduleKey` (os demais nós usam `moduleKey` nulo).
- **Tipos:** todos os `type` declarados em `src/main/java`, inclusive tipos aninhados de membro (tipos locais/anônimos não são modelados). `metadata.symbolKind` ∈ `class`, `interface`, `record`, `enum`, `annotation`; `metadata.annotations` é a lista ordenada de nomes simples (anotações qualificadas contam pelo nome simples).
- **Estereótipo (`metadata.stereotype`):** primeira regra aplicável, nesta ordem: (1) `@RestController`/`@Controller`/`@RestControllerAdvice`/`@ControllerAdvice` → `controller`; (2) `@Repository` → `repository`; (3) `@Service` → `service`; (4) `@Configuration`/`@SpringBootApplication` → `configuration`; (5) `@FeignClient` → `client`; (6) `@Entity` → `entity`; (7) método com `@Scheduled` → `job`; (8) método com `@EventListener`/`@KafkaListener`/`@RabbitListener`/`@JmsListener`/`@TransactionalEventListener`/`@StreamListener` → `listener`; senão `unknown`.
- **Funções:** métodos, construtores, construtor compacto de record e membros de anotação. `metadata`: `ownerKey`, `signature`, `visibility` (`public`/`protected`/`private`/`package-private`; método de interface sem modificador é `public`), `isStatic`, `isConstructor`, `annotations` ordenadas. Evidência é o span da declaração. Não são sintetizados acessores/constructores implícitos de record, getters/setters Lombok nem lambdas.

Sem classpath, o reconhecimento de anotações e tipos usa o **nome simples** e o índice de tipos do snapshot — anotação de mesmo nome de outra biblioteca pode ser confundida; isso é uma limitação declarada (ADR-0012), não um erro silencioso.

### 4.2 Endpoints Spring MVC

- Anotações de método: `@GetMapping`, `@PostMapping`, `@PutMapping`, `@DeleteMapping`, `@PatchMapping` e `@RequestMapping`; prefixo de classe: `@RequestMapping`. Lê `value`/`path` (string ou array de strings literais) e, em `@RequestMapping`, `method = RequestMethod.X` (simples, array ou qualificado `*.RequestMethod`).
- Combina prefixo de classe × path do método × métodos; sem `method`, o endpoint fica `ANY`; classe e método restritos usam interseção (vazia → `ENDPOINT_METHOD_CONFLICT`). O path normalizado recebe `/` inicial, barras consecutivas colapsam e barra final é removida exceto na raiz `/`. Duplicatas da mesma chave acumulam evidências e relações `handled_by` distintas por handler.
- `metadata` do endpoint: `httpMethod`, `path`, `framework = "spring_mvc"`; `name = "<METHOD> <path>"`; evidência da anotação do método e, quando houver, do `@RequestMapping` de classe.
- Expressão não literal nunca vira endpoint: em array misto, os membros literais são emitidos e o restante gera diagnóstico; se só houver expressão dinâmica, nada é emitido.

### 4.3 Hierarquia, injeção de dependência e entidades

- **Hierarquia:** `extends`/`implements` de classes, interfaces, enums e records. O alvo é resolvido pelo índice de tipos do snapshot (imports explícitos, mesmo pacote, tipos aninhados do dono e wildcards não estáticos). Resolvido → aresta `resolved` para o `type` alvo; externo/desconhecido/ambíguo → nó `unresolved` + aresta `direct` com a mesma evidência.
- **DI estrutural:** só em tipos gerenciados pelo Spring (`@RestController`, `@Controller`, variantes `*Advice`, `@Service`, `@Repository`, `@Configuration`, `@Component`, `@SpringBootApplication`, `@FeignClient`). Campos não estáticos: anotados `@Autowired`/`@Resource`/`@Inject` ou `final` sem inicializador (construtor explícito ou Lombok `@RequiredArgsConstructor`). Construtores: se houver algum anotado, só os anotados; senão, o único construtor explícito. `@Value` (em campo ou parâmetro), primitivos e tipos não nominais são ignorados; `@Autowired` em campo é suportado mesmo com zero ocorrências no corpus de referência.
- Cada dependência gera uma única aresta `depends_on` do `type` dono para o `type` alvo (`derivation = resolved`, `attributes.mechanism = "injection"`) ou para um nó `unresolved` (`direct`); ocorrências múltiplas (campo + construtor) acumulam evidências no mesmo par. Evidência é o span da referência de tipo.
- **Entidades:** tipos com `@Entity`. Com `@Table(name = literal)`, a tabela `schema.nome` (schema padrão `public` ou literal de `@Table(schema)`) é procurada nas tabelas de migrations → aresta `maps_to` `direct`, `via = table_annotation`. Sem nome explícito, deriva `camelCase → snake_case` pela heurística `spring-naming-to-table` versão `1` (`inferred`, `confidence = medium`, `via = naming_strategy`). Nome/schema não literal → `ENTITY_TABLE_UNRESOLVED`, sem aresta; tabela ausente → `ENTITY_TABLE_NOT_FOUND`, sem aresta e sem inventar nó `table`.

### 4.4 Tabelas via migrations

- Lê recursivamente `src/main/resources/db/migration/**/*.sql` em ordem determinística. Comentários `--`/`/* */` e literais entre aspas simples (incluindo `''`) são mascarados preservando tamanho/linhas antes do match, evitando falsos `CREATE TABLE`.
- Extrai `CREATE [OR REPLACE] [UNLOGGED] [TEMPORARY] TABLE [IF NOT EXISTS] [schema.]tabela`. Identificador sem aspas é dobrado para minúsculo (regra PostgreSQL); entre aspas preserva caixa; schema padrão `public`. `metadata = {schema, name, origin: "migration"}`; `language = "sql"`; evidência no trecho `CREATE TABLE` da migration. Colunas, constraints e relacionamentos não são extraídos nesta fatia.

### 4.5 Fora da F2a

Resolução de chamadas e heurísticas Lombok/Spring Data/assinaturas externas/logging, `reads`/`writes`, `calls_external`, async/config allowlist (F2b); correlação, modelo canônico, fluxos, cobertura e persistência (F2c); API de consulta (F2d); worker TypeScript/React (F5). O contrato `facts v0` aceita apenas evolução aditiva compatível; quebra exige nova versão e ADR.

## 5. Segurança e limites

O worker trata o snapshot como dado não confiável: não faz rede, não lê `.env`/segredos, não executa código do projeto, rejeita DTD/XXE no POM, escapa o JSON pelo Jackson, ignora symlinks e limita tamanho por arquivo. Mensagens de diagnóstico e `hint` são sanitizadas (controles removidos, limites de caracteres) e nunca incluem blocos de código; nenhum trecho de arquivo é copiado para logs. O threat model completo está em [seguranca.md](../qualidade/seguranca.md).

## 6. Testes críticos

O gate roda `cd workers/java && ./mvnw verify` (JUnit 5 + JaCoCo ≥ 75% de linhas) e o smoke do fat jar em fixture via `scripts/check-worker-java.sh`. Fixtures sintéticos versionados ficam em `workers/java/src/test/resources/fixtures/`.

- `FactsExtractorTest`: schema `facts v0`, determinismo byte-a-byte, módulo, tipos/estereótipos/funções, endpoints/`handled_by`, tabelas mascaradas, `maps_to` direto/inferido, hierarquia, DI resolvida/não resolvida, evidências/ordenação.
- `NegativeExtractionTest`: path/método dinâmico, conflito de métodos, entidade sem tabela/nome dinâmico, parse error, tipos ambíguos/externos → diagnóstico ou `unresolved`, nunca endpoint/aresta inventados.
- `PomAndXmlSafetyTest`: POM ausente, DTD/entidade externa rejeitada sem vazamento, POM malformado e fonte ausente.
- `SecurityLimitsTest`: arquivo grande, UTF-8 inválido, symlink, migration grande/symlink, mascaramento SQL e identificadores.
- `WorkerCliTest`: códigos de saída, escrita atômica/sem temporário, preservação do output em falha, determinismo.
- `SchemaValidatorTest`, `CollectorAndUtilitiesTest`, `ExtractSupportTest`: validador do schema (positivo/negativo) e utilitários de chave/span/sanitização/path.
