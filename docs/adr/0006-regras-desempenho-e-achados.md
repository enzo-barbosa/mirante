# ADR-0006 — Regras de desempenho e contrato de achados

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0007](0007-camada-ia-e-recuperacao.md) · [modelo-arquitetural.md](../arquitetura/modelo-arquitetural.md)
- **Revisar quando:** o overlay de runtime existir (categoria `hypothesis`), uma regra se mostrar ruidosa no corpus ou o catálogo pós-MVP for priorizado.

## Contexto

A análise de desempenho é um dos pilares do produto, mas quase tudo que se afirma estaticamente sobre desempenho depende de runtime (cardinalidade, latência, plano de execução, frequência). O usuário pediu explicitamente distinção entre problema com evidência concreta, padrão de risco, hipótese e oportunidade, e recomendação contextualizada — nada de "adicione cache". Uma recomendação errada destrói mais confiança do que uma feature ausente. Ao mesmo tempo, é preciso entregar valor real no MVP sem depender de observabilidade de execução.

## Decisão

- **Motor determinístico de regras** no backend, após a correlação e antes da publicação; lê modelo em memória + fatos + fatos de configuração; sem rede, relógio, aleatório ou LLM. Exceção de regra vira `Diagnostic` (`RULE_ERROR`) e as demais seguem; schema inválido derruba o run.
- **Registro versionado:** cada regra tem `id` (`PERF-001`…), `slug`, `version`, categoria, requisitos e seção no doc dono; o run grava `rulesetVersion` (hash de `id@version`). Teste de CI garante paridade registro ↔ doc ↔ fixtures.
- **Catálogo do MVP:**
  - **PERF-001 `query-in-loop`** — chamada resolvida a função com dono `repository` ou aresta `reads`/`writes` dentro de laço/stream que itera coleção; `risk_pattern`; confiança alta com alvo resolvido; agrupa por (função hospedeira, alvo).
  - **PERF-002 `lazy-association-in-loop`** — acesso a getter de associação `LAZY` (ou default LAZY de `@OneToMany`/`@ManyToMany`) em laço sobre entidades; `risk_pattern`; confiança média (Lombok/fetch default/sessão); ignora se houver `join fetch`/`@EntityGraph`.
  - **PERF-003 `sequential-independent-calls`** — ≥ 2 chamadas consecutivas sem dependência de dados/estado a serviços externos ou leituras de repositório, fora de laço e de `@Transactional`; `opportunity`; confiança média; premissa de independência/idempotência explícita.
  - **PERF-004 `unpaginated-collection-endpoint`** — endpoint que retorna coleção e cujo fluxo tem leitura de tabela sem paginação/limite (`Pageable`, `Page`/`Slice`, `LIMIT`/`first`/`top`); `risk_pattern`; confiança alta na estrutura; afirma ausência de limite, não lentidão.
  - **PERF-005 `external-call-inside-transaction`** — caminho resolvido de método `@Transactional` até `calls_external` sem fronteira assíncrona; `risk_pattern`; confiança alta via proxy, média com auto-invocação/ambiguidade.
- **Confiança:** `high` (tudo `direct`/`resolved`, sem heurística relevante), `medium` (exige premissa documentada ou elo `inferred`), `low` (**não emite**; vira diagnóstico de cobertura). Categoria é o tipo do achado; confiança é a reliability da detecção; impacto não é afirmado.
- **Amplificadores como fatos de contexto** (`open-in-view`, fetch `EAGER`, timeouts de cliente, `@Async`, `readOnly`): entram em `inputs`/premissas e no detalhe de nó/fluxo, não como achados isolados no MVP.
- **Anatomia e identidade:** `Finding` conforme [modelo-arquitetural.md](../arquitetura/modelo-arquitetural.md) — âncoras, evidências, premissas, verificação, `recommendation {action, expectedBenefit, risks}`, refutação, insumos; `title`/`summary`/recomendação determinísticos em pt-BR; fingerprint sem linha/coluna; agrupamento por âncora lógica. **Sem severidade/impacto numérico.**
- **Fora do MVP:** índice ausente/consulta lenta (exige dados/`EXPLAIN`/runtime), cache ausente, conversão async, timeout ausente, over-fetch/DTO, batch size, chamadas redundantes e categoria `hypothesis` (reservada ao runtime).
- **Avaliação:** todo achado emitido na Editalux é revisado manualmente; fixture negativa é tão obrigatória quanto positiva; não há meta de volume de achados — a métrica é precisão.
- A IA (ADR-0007) nunca dispara, classifica ou apaga achado; apenas redige uma `Explanation` separada a partir do achado determinístico e das evidências.

## Consequências

- O MVP tende a emitir poucos achados, mas cada um é defensável, rastreável e verificável.
- As regras dependem de fatos extraídos com cuidado (laços, def-use, fetch types, anotações transacionais, paginação, configuração) — o contrato de fatos precisa suportá-los desde F2.
- O catálogo e a política anti-falso-positivo viram o doc dono `arquitetura/regras-desempenho.md` em F6, com receitas de verificação por regra.
- A categoria `structural_fact` permanece no schema para quando um fato valer como achado; neste catálogo inicial nenhuma regra precisa dela.
- Quando o overlay de runtime chegar, ele complementa os achados (não substitui o estático) e habilita `hypothesis` e as regras adiadas.

## Alternativas descartadas

- **Pedir ao LLM para "achar problemas de desempenho":** não determinístico, sem evidência auditável, caro e sujeito a alucinação.
- **Emitir índice/cache/timeout/async já no MVP:** afirmação além da evidência disponível, com alto risco de falso positivo.
- **Severidade ou impacto numérico estático:** falsa precisão; impacto depende de frequência, cardinalidade e runtime.
- **Um achado por ocorrência de linha:** inunda a UI e duplica a mesma causa raiz; agrupamos por âncora lógica.
- **Recomendação genérica em texto livre:** o usuário pediu explicitamente recomendação contextualizada, com riscos e verificação; o template determinístico da regra garante isso.
- **Confiança baixa emitida:** ruído; vira diagnóstico de cobertura.
