# ADR-0013 — Códigos de erro da API em inglês

- **Status:** Aceita
- **Data:** 2026-12-20
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0008](0008-contas-fila-e-limites.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [visão geral](../arquitetura/visao-geral.md) · [plataforma](../arquitetura/plataforma.md) · [persistência](../arquitetura/persistencia.md)
- **Revisar quando:** a API ganhar versionamento público com outro contrato de erros, ou uma camada de localização precisar mudar a representação dos códigos.

## Contexto

O invariante de arquitetura diz que schema/API/código usam inglês e docs/UI usam pt-BR. A F2 já consolidou códigos de erro de API em inglês (`FACTS_INVALID`, `ARTIFACT_TOO_LARGE`, `RUN_NOT_FOUND`, `RUN_NOT_SUCCEEDED`, etc.) no mesmo envelope `{"error":{"code","message"}}`.

Os ADR-0008 e ADR-0009, escritos antes de existir catálogo executável, citam exemplos em português (`ANALISE_INTERROMPIDA`, `FILA_CHEIA`, `ZIP_INVALIDO`, `ZIP_MUITO_GRANDE`, `LIMITE_ARQUIVOS_EXCEDIDO`). A F3 precisa fechar o catálogo de contas, fila e ingestão sem misturar idiomas no contrato nem renomear códigos depois que clientes/UI/logs dependerem deles. O público principal é brasileiro, mas o projeto pode ser compartilhado em comunidade internacional; mensagens e UI continuam em pt-BR.

## Decisão

- **Códigos de erro da API são identificadores estáveis em inglês**, em maiúsculas com `snake_case` (`UNAUTHENTICATED`, `CSRF_INVALID`, `PROJECT_LIMIT_REACHED`, `QUEUE_FULL`, `ANALYSIS_INTERRUPTED`, `ZIP_INVALID`, `ZIP_TOO_LARGE`, `FILE_LIMIT_EXCEEDED`, etc.). Eles pertencem ao contrato técnico, não à camada de apresentação.
- **Mensagens e UI ficam em pt-BR** (`error.message`, textos de tela e docs). A UI pode mapear o `code` para texto localizado; a mensagem não é contrato de tradução nem substitui o código.
- **Catálogo canônico no doc dono:** cada fase documenta seus códigos, status HTTP e significado em `arquitetura/plataforma.md`, `arquitetura/ingestao.md` ou no doc de domínio correspondente. O envelope continua `{"error":{"code":"...","message":"..."}}`, sem stacktrace, SQL, fonte, segredo ou caminho absoluto.
- **Os nomes em português citados nos ADR-0008 e ADR-0009 são descritivos** e ficam substituídos por esta nomenclatura em inglês para o contrato da API; as demais decisões dos dois ADRs permanecem válidas. Este ADR não altera schema, modelo, regras ou limites.
- Renomear um código depois de publicado exige versionamento/migração de contrato; não é feito por conveniência de tradução.

## Consequências

- A API mantém um único idioma técnico, alinhado ao `model v0`/`facts v0` e aos códigos já existentes da F2.
- Clientes, logs e testes podem comparar `code` sem depender de texto em português; a UI/tradução fica livre para exibir mensagens em pt-BR (ou outro idioma no futuro).
- Novos códigos entram primeiro no doc dono e nos testes; o código nunca é deduzido de `message`.
- Os exemplos em português dos ADR-0008/0009 continuam no histórico, mas não são os valores literais da API.

## Alternativas descartadas

- **Códigos em português:** misturariam idiomas com a F2 e o invariante de API/código em inglês; dificultariam reutilização internacional e renomeação futura sem quebra de contrato.
- **Código localizado por idioma (pt-BR/en):** exigiria negociação de idioma no servidor ou duplicação de códigos, sem ganho para o MVP; o código deve ser estável e a mensagem/apresentação é que traduz.
- **Aliases bilíngues (`ZIP_INVALID` e `ZIP_INVALIDO`):** dois nomes para o mesmo fato violam o dono único do vocabulário e criam ambiguidade em logs/testes.
