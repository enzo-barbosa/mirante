# ADR-0007 — Camada de IA e recuperação estruturada

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0006](0006-regras-desempenho-e-achados.md) · [ADR-0008](0008-contas-fila-e-limites.md) · [seguranca.md](../qualidade/seguranca.md)
- **Revisar quando:** a avaliação de F7 mostrar misses semânticos, o provedor mudar termos/preços, ou surgir requisito de busca entre projetos/modelo local.

## Contexto

A IA é importante para explicar arquitetura e responder perguntas, mas não deve ser responsável por parsing, modelagem ou decisão de fato. Mandar o repositório inteiro ao modelo é caro (na Editalux, ~500–800 mil tokens por pergunta), frágil, pior em qualidade e amplia prompt injection. O termo "RAG" costuma ser confundido com RAG vetorial, mas recuperar contexto antes de gerar já é o núcleo do desenho — e o nosso índice natural é o modelo arquitetural + fluxos + achados + evidências, já estruturado. O autor tem assinatura OpenCode Go (US$ 10/mês, limite de uso promocional de até US$ 100/mês no DeepSeek V4.1 Flash), cujo endpoint é desenhado para agentes de código e monitorado contra abuso; para uma aplicação pública multiusuário em produção, o caminho adequado é crédito pay-as-you-go (OpenCode Console ou outro provedor). A máquina de estado precisa manter custo previsível sem virar um sistema de cobrança.

## Decisão

- **A IA é a última fase (F7, MVP-2)** e é uma camada de interpretação **desacoplada e desligável** (`app.ai.enabled`; desligada por padrão até existir chave configurada). O produto determinístico funciona completo sem ela.
- **Recuperação estruturada, não RAG vetorial no MVP:** o contexto é montado a partir do modelo canônico (subgrafo de vizinhança limitado, fluxos pré-computados, achados ancorados, assinaturas e trechos de código por span de evidência) com orçamento de tokens. Perguntas exploratórias usam ferramentas **read-only** (`get_node`, `neighbors`, `get_flow`, `get_finding`, `read_span`, `search_symbol`) com limite de passos/respostas. **Sem banco vetorial/embeddings no MVP**; busca lexical e travessia de grafo bastam.
- **Fundamentação obrigatória:** resposta em formato estruturado de afirmações com IDs de evidência; o servidor valida que cada ID existia no contexto e que trechos citados são verbatim; o que não valida é descartado/exposto como lacuna; fallback explícito "não há evidência na análise". IA não cria nó, relação, fluxo, achado ou evidência; `Explanation` é artefato separado, com versão de modelo, prompt e manifesto de contexto.
- **Provedor:** cliente LLM OpenAI-compatible configurável por ambiente (base URL, model ID, chave); sem biblioteca/framework de agentes. **DeepSeek V4.1 Flash 1214** como modelo inicial viável (tools, structured output, raciocínio configurável, custo baixo), sem hardcode — troca de modelo/provedor é configuração.
- **Uso do Go × produção:** Go apenas em desenvolvimento/demonstração pessoal, dentro do uso pretendido (tráfego de agente de código; não serve de base para aplicação pública multiusuário). Em produção, **créditos pay-as-you-go** (OpenCode Console — mesma família de API, base URL própria — ou outro provedor) com **chave de servidor** (service account quando disponível), **orçamento global**, **quota por usuário**, registro de custo/uso por chamada e teto de fallback.
- **Economia de tokens:** contexto seletivo (ordem de 5–20 mil tokens por interação em vez de 500–800 mil), resumos/explicações cacheados por versão de análise, leitura de prompt cache quando disponível, nenhum dump de repositório, nenhum uso de LLM em parsing/análise.
- **Segurança e privacidade:** consentimento/transparência sobre envio de trechos a provedor externo; exclusão de `.env`/segredos por allowlist e redaction; código analisado é dado não confiável (prompt injection); ferramentas sem escrita; saída exibida como texto; chave nunca no frontend; log de uso sem conteúdo de prompt/resposta.
- **Avaliação:** conjunto-ouro sobre a Editalux com perguntas e evidências esperadas; 100% de citações válidas e nenhuma entidade inexistente; avaliação com modelo real é separada, opt-in e registra modelo, prompt, custo; não roda em teste unitário.
- **Evolução condicionada:** busca híbrida com `pgvector` no mesmo PostgreSQL só se a avaliação mostrar misses semânticos relevantes; modelo local ou outro provedor por configuração.

## Consequências

- Custo de IA fica previsível e baixo: o núcleo não gasta tokens; a IA gasta por interação com teto, quota e cache.
- A aplicação depende de um contrato de contexto, ferramentas e validação de citação (`arquitetura/ia.md`, F7) e de um conjunto-ouro de avaliação.
- A chave de desenvolvimento (Go) e a de produção (pay-as-you-go) são configurações diferentes do mesmo cliente; nenhuma vai para o SPA.
- A resposta da IA nunca é fonte de verdade; a UI mostra evidências e distingue fato de interpretação.
- Sem RAG vetorial no MVP, a complexidade de chunking/embeddings/reindexação não entra antes de haver evidência de necessidade.

## Alternativas descartadas

- **Despejar o repositório inteiro na janela de contexto:** ~30–40× mais caro para a Editalux, pior qualidade, mais superfície de injection e não escala para repositórios maiores.
- **RAG vetorial sobre chunks como mecanismo principal:** não entende relações, fluxos nem evidências; chunking/reindexação caros; trechos soltos perdem o caminho que explica a operação.
- **GraphRAG com extração de grafo por LLM:** caro e não determinístico; nosso grafo já é construído por parsers.
- **Usar o plano Go como backend da aplicação pública:** desenho e política do Go são para agentes de código; arrisca limite/abuso e acopla o produto a uma assinatura pessoal.
- **Agentes autônomos/multi-agente escrevendo no modelo ou no código:** sem ganho para interpretação fundamentada e muito risco.
- **Modelo local primeiro:** custo de infraestrutura e qualidade incertos; fica como opção de configuração futura.
