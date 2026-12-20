# Cobertura de resolução pós-heurísticas — F2b

> **Data:** 2026-12-19
> **Status:** registrado; referência para a ressalva do [ADR-0012](../adr/0012-parser-java-e-contrato-de-fatos.md) e base para a F2c
> **Natureza:** snapshot datado (não é dono de regra). Somente números agregados: nenhum código-fonte, segredo, caminho ou nome interno da Editalux é reproduzido.

## 1. Pergunta e método

Depois das heurísticas determinísticas da F2b (`lombok-accessor`, `record-accessor`, `spring-data-crud`, `spring-data-query-method`, `project-receiver-fallback`, `logging-ignored`, `http-client-pattern`), a cobertura de chamadas com **receptor do projeto** atingiu a referência de ~85% do ADR-0012 sem classpath, ou ainda é necessário avaliar classpath via Maven Resolver (sem build) em ADR novo?

- Worker Java F2b (fat jar, JavaParser 3.29.0 + SymbolSolver source-only: `JavaParserTypeSolver` de `src/main/java` + `ReflectionTypeSolver` JRE; sem jars do projeto, sem rede, sem build), JAVA_21.
- Leitura manual somente-leitura do checkout local da Editalux; saída em `/tmp/opencode`, não versionada; duas execuções byte-a-byte idênticas; schema `facts v0` (Draft 2020-12) validado.
- **Corpus:** backend Java — 380 arquivos, 28.361 linhas, 20 controllers, 27 migrations, 473 tipos, 77 endpoints.
- Não há código-fonte nem segredo da Editalux neste repositório; a configuração lida pelo worker é restrita à allowlist de URLs base (`*base-url`/`*baseUrl`/`*base_uri`/`*baseUri`) e valores com placeholder de ambiente não são resolvidos.

## 2. Resultado na Editalux

`call_sites` = 8.333 chamadas de método processadas (inclui chamadas a JDK/bibliotecas externas; construções de tipos do projeto com construtor explícito também contam).

| Métrica | Valor | Fração de `call_sites` |
|---|---:|---:|
| Chamadas resolvidas por símbolo (`calls_resolved`) | 2.348 | 28,2% |
| Chamadas inferidas por heurística (`calls_inferred`) | 1.902 | 22,8% |
| Chamadas não resolvidas (`calls_unresolved`) | 3.870 | 46,4% |
| — `symbol_not_found` | 3.113 | 37,4% |
| — `dynamic` | 757 | 9,1% |
| Logging ignorado (`calls_ignored_logging`) | 213 | 2,6% |
| Chamadas externas resolvidas (`external_calls`) | 0 | 0,0% |
| **Receptor do projeto (`calls_project_receiver`)** | **4.288** | **51,5%** |
| — resolvidas (`calls_project_receiver_resolved`) | 2.348 | 54,8% do projeto |
| — inferidas (`calls_project_receiver_inferred`) | 1.902 | 44,4% do projeto |
| — não resolvidas (`calls_project_receiver_unresolved`) | 38 | 0,9% do projeto |
| **Projeto resolvidas + inferidas** | **4.250 / 4.288** | **99,1%** |
| Chamadas implícitas/`this`/`super` (`calls_implicit_receiver`) | 968 | 11,6% |

**Heurísticas aplicadas (sites):** `lombok-accessor` 857, `record-accessor` 546, `project-receiver-fallback` 375 (6 sites ambíguos com uma aresta `inferred` low por candidato + diagnóstico), `spring-data-crud` 124, `logging-ignored` 213, `http-client-pattern` 13 (tentativas de cliente HTTP todas com URL base não resolvida — ver abaixo).

**Relações e artefato:** 3.693 nós / 7.002 relações; 77 endpoints, 27 tabelas, 27 `maps_to` (sem regressão da F2a); `reads` 88, `writes` 60, `calls` 6.249, `calls_external` 13; 1.013 funções sintéticas; 766 nós `unresolved` (31 de tipo, 13 `external_service`, 722 de função). Diagnósticos: 19 (`CALL_AMBIGUOUS` 6, `EXTERNAL_URL_UNRESOLVED` 13).

**Custo:** ~8,9–9,2 s de parede e pico ~655–726 MB de RSS (JVM sem `-Xmx` explícito); duas execuções byte-a-byte idênticas. O aumento frente à F2a (~3,3 s / ~309 MB) vem do SymbolSolver e da resolução de chamadas; o orquestrador aplicará timeout/memória em F2c/F3.

**Externos:** as 13 chamadas de cliente HTTP (`RestClient`) da Editalux têm URL base vinda de placeholders de ambiente em `application.properties`; o worker source-only não lê `.env` nem resolve placeholders fora da allowlist, então nenhuma `external_service` foi inventada e as 13 viraram `unresolved` (`expectedKind: external_service`) + `EXTERNAL_URL_UNRESOLVED` (`external_urls_unresolved` 13).

## 3. Fixture sintético versionado (`resolution-demo`)

Validação no CI (49 testes no módulo, JaCoCo 85,6% de linhas (2306/2694) ≥ 75%) sem rede e sem código da Editalux:

- `call_sites` 34 → resolvidas 8, inferidas 13, não resolvidas 6, logging ignorado 2, externas resolvidas 5; `calls_ambiguous_sites` 1; receptor do projeto 21 (resolvidas 8, inferidas 13, não resolvidas 0); implícitas 2.
- Heurísticas: `lombok-accessor` 6, `record-accessor` 1, `spring-data-crud` 4, `project-receiver-fallback` 2, `logging-ignored` 2, `http-client-pattern` 8 (5 resolvidas + 3 tentativas dinâmicas).
- Relações: `reads` 3, `writes` 3, `calls_external` 8 (5 serviços externos + 3 `unresolved`), `synthetic_functions` 9.
- Config allowlist: URLs base de `application.yml` resolvidas com evidência `sourceType: config`; segredos/chaves fora da allowlist (`api-key`, `datasource.password`, query de URL) ausentes do JSON; URL com query/userinfo/fragment rejeitada ou sanitizada; `external_service` só para origens `https`.

## 4. Leitura e decisão sobre a ressalva do ADR-0012

- **Referência de ~85% com receptor do projeto: atingida.** A F1 media 67,5% de chamadas resolvidas por símbolo com receptor do projeto; a F2b fecha em **99,1% resolvidas + inferidas** (54,8% por resolução semântica direta e 44,4% por heurísticas versionadas com confiança e evidência), restando **0,9% (38 sites) `unresolved` explícitos**.
- **Cobertura total é menor por desenho:** 46,4% das chamadas totais são bibliotecas/JDK (`String`, `List`, `Optional`, `ObjectMapper`, etc.) e clientes externos, que o source-only não resolve e ficam visíveis como `unresolved` (sem virar nó de função do projeto); isso não é falha das chamadas internas e será filtrado nas projeções/regras (com cobertura visível).
- **Decisão recomendada:** não abrir ADR de classpath via Maven Resolver agora. Reavaliar em F2c depois de construir os fluxos e medir se os 0,9% de chamadas internas não resolvidas e as arestas `inferred` prejudicam os fluxos/regras; qualquer classpath continua condicionado a ADR novo (ADR-0012).
- **Limites:** métrica de um único corpus e execução; heurísticas reconhecem APIs/padrões documentados em `analisadores.md` e não substituem classpath; clientes HTTP com URL de ambiente exigem configuração explícita/allowlist futura ou permanecem `unresolved`; a cobertura oficial do modelo será agregada pela correlação (F2c) a partir de `coverage`, `unresolved` e diagnósticos.
