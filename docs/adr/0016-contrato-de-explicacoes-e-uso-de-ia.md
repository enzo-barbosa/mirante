# ADR-0016 — Contrato de `Explanation`, contexto e uso de IA

- **Status:** Aceita
- **Data:** 2026-12-22
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0007](0007-camada-ia-e-recuperacao.md) · [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0008](0008-contas-fila-e-limites.md) · [ADR-0013](0013-codigos-de-erro-da-api-em-ingles.md) · [seguranca.md](../qualidade/seguranca.md) · [ia.md](../arquitetura/ia.md)
- **Revisar quando:** a avaliação mostrar necessidade de novo campo/versão de `Explanation`, mudar o modelo de consentimento ou as quotas/orçamento, ou a F7 revelar necessidade de persistir perguntas livres.

## Contexto

O [ADR-0007](0007-camada-ia-e-recuperacao.md) fixou a direção da camada de IA: interpretação desacoplada e desligável, contexto seletivo, ferramentas read-only, citações validadas e provedor configurável. A F7 precisa agora de um contrato concreto para o artefato `Explanation`, para o contexto enviado ao provedor, para o uso/custo e para o consentimento — sem transformar o LLM em fonte de fato nem alterar o `model v0`.

## Decisão

- **`Explanation` é artefato separado e versionado:** `contracts/schemas/ai/v0/explanation.schema.json`, sem alterar `model v0`. Contém afirmações (`claims`) com citações `{evidenceId, quote}`, lacunas explícitas, fallback `"não há evidência na análise"`, versão de modelo/prompt e manifesto de contexto. O servidor só aceita citação cujo `evidenceId` exista no contexto e cujo `quote` seja trecho verbatim do conteúdo de evidência enviado; citação inválida é descartada e afirmação sem citação válida vira lacuna. Resposta estruturalmente inválida do provedor é falha de provedor, não `Explanation`.
- **Contexto seletivo e determinístico:** o builder lê o modelo persistido (nós, relações, fluxos, achados) e trechos por span de evidência via serviço seguro existente, com allowlist de tipos de evidência, exclusão de caminhos sensíveis, redaction de segredos, limites de itens/linhas/caracteres e orçamento aproximado de tokens (default 8000; estimativa conservadora de 1 token por 3 bytes UTF-8). Truncamento e omissões são explícitos no manifesto (`truncated`, `omittedEvidence`, `redactions`). Sem banco vetorial, embeddings ou envio do repositório inteiro.
- **Ferramentas read-only:** `get_node`, `neighbors`, `get_flow`, `get_finding`, `read_span`, `search_symbol`; máximo de 4 passos por interação; somente dados do run do dono e o mesmo leitor seguro de trechos; nenhuma ferramenta escreve no modelo, em achados, em evidências ou em arquivos.
- **Consentimento por requisição:** cada chamada de geração exige `consent: true` explícito; a UI mostra o provedor e que trechos selecionados serão enviados a serviço externo. Não há opt-in persistente de conta nesta fase.
- **Persistência e retenção:** explicações de módulo/fluxo/achado são cacheadas por `(run, kind, targetKey, provider, modelId, promptVersion, contextVersion)`; perguntas livres não guardam histórico, apenas uso/custo. O log/tabela de uso nunca contém prompt, pergunta ou resposta. A migração `V5` (F7b) cria as tabelas de cache e uso descritas em [persistencia.md](../arquitetura/persistencia.md).
- **Provedor e configuração:** cliente OpenAI-compatible configurável por ambiente (`app.ai.*`, chave somente no servidor, IA desligada por padrão); sem biblioteca/framework de agentes e sem modelo hardcoded. Preços por milhão de tokens são configuração, não constante de código.
- **Quotas e orçamento iniciais (calibráveis):** 20 requisições por usuário/dia, 200 mil tokens por usuário/dia, teto global de US$ 5/mês, timeout de 45 s, orçamento de contexto de 8 mil tokens e até 4 passos de ferramenta. A checagem/reserva é transacional e conservadora; falha do provedor não devolve `Explanation` parcial.
- **Avaliação:** o gate é 100% determinístico e sem LLM/rede (contexto, redaction, validação, schema e gold set sintético). Avaliação com modelo real é separada, opt-in, registra modelo/prompt/custo e nunca roda em teste unitário; o corpus Editalux depende de checkout/snapshot disponível e mantém a ressalva registrada em `estado.md` enquanto ausente.

## Consequências

- F7a pode entregar contrato, builder, validador e gold set sem depender de chave ou rede; F7b liga cliente, persistência, quotas e API; F7c entrega UI e avaliação opt-in.
- `Explanation` nunca é fonte de verdade: UI distingue interpretação de fato determinístico e cada citação abre a evidência original.
- Custo e privacidade ficam previsíveis: sem chamadas no pipeline determinístico, sem conteúdo de usuário em log/uso, com teto por usuário e global.
- Qualquer nova ferramenta, mudança de consentimento, ampliação de retenção ou persistência de pergunta livre exige revisão deste ADR.

## Alternativas descartadas

- **Colocar `Explanation` dentro do `model v0`:** misturaria fato determinístico com interpretação e exigiria nova versão do modelo; o ADR-0004 e o ADR-0007 já separam os artefatos.
- **Consentimento persistente por conta:** reduz cliques, mas esconde o envio continuado de novos trechos; o consentimento explícito por requisição é mais simples e auditável no MVP.
- **Guardar histórico completo de perguntas/respostas:** amplia dados pessoais/código no banco sem necessidade do produto; uso/custo sem conteúdo basta para quota e transparência.
- **Contexto montado com o repositório inteiro ou busca vetorial:** caro, ruidoso e fora do desenho do ADR-0007.
- **Confiar no `review`/schema do provedor sem revalidar no servidor:** prompt injection e alucinação poderiam citar evidência inexistente ou adulterada; a validação de ID e trecho verbatim é obrigatória no servidor.
