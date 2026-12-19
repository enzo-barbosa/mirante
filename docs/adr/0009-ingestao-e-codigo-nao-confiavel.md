# ADR-0009 — Ingestão e segurança de código não confiável

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0002](0002-stack-e-empacotamento.md) · [ADR-0003](0003-arquitetura-modular-workers.md) · [ADR-0008](0008-contas-fila-e-limites.md) · [seguranca.md](../qualidade/seguranca.md)
- **Revisar quando:** repositórios privados entrarem, uma nova linguagem/parser for adicionada, ou o threat model exigir sandbox mais forte que subprocesso.

## Contexto

Usuários enviam ZIPs ou links de repositórios que não controlamos. A VPS também roda a Editalux em produção, com serviços internos e segredos. Um link pode virar SSRF; um ZIP pode explorar path traversal, symlink ou zip bomb; um parser pode estourar memória/tempo; um trecho de código pode tentar XSS na UI ou prompt injection na IA; e nada do projeto analisado pode ser executado. O escopo é portfólio e a operação é uma pessoa — as mitigações precisam ser fortes, claras e testáveis, sem virar um produto de segurança.

## Decisão

- **GitHub público apenas**, sem `git clone` de URL arbitrária e sem caminho local de disco como fonte. URL aceita: `https://github.com/<owner>/<repo>` e opcionalmente `/tree/<ref>`; regex estrita, sem credenciais/query/porta/outro host. Download pelo **tarball oficial** (`codeload.github.com`), com metadados via API, **allowlist de hosts** (`github.com`, `api.github.com`, `codeload.github.com`), validação de redirecionamentos, timeout de conexão/leitura e teto de bytes durante o stream (não confia em `Content-Length`). Sem submódulos e sem Git LFS (ponteiros viram arquivo ignorado). `source_ref` guarda URL + commit SHA resolvido quando disponível; o `content_hash` é a identidade. Token GitHub de servidor é opcional (rate limit), nunca token de usuário. Repositório privado/inexistente responde como "não encontrado ou não suportado".
- **ZIP:** upload em streaming pelo endpoint multipart com limites aplicados na borda; extração **manual** com Apache Commons Compress (sem `unzip` de sistema) rejeitando caminho absoluto, `..`, symlink/hardlink/arquivo especial, validando o caminho canônico dentro do workspace, aplicando tetos de entradas, tamanho total, tamanho por entrada e razão de compressão, ignorando ZIP aninhado. Violação gera código de erro estável no catálogo (`ZIP_INVALIDO`, `ZIP_MUITO_GRANDE`, `LIMITE_ARQUIVOS_EXCEDIDO` etc.).
- **Snapshot** nasce `pending`, vira `ready` ao fim da ingestão (ou `failed`); o workspace temporário é apagado ao final; arquivos-fonte ficam em diretório imutável por snapshot.
- **Nunca executar código do projeto analisado:** sem `mvn`, `npm`, build, script, hook, annotation processor ou instalação de dependência; o worker TS usa o TypeScript Compiler API como biblioteca, não o `tsc` do projeto.
- **Workers em subprocesso com limites e ambiente sanitizado:** timeout, teto de memória, argumentos fixos sem shell, diretório de trabalho restrito, saída em arquivo; **sem rede** e sem herdar segredos do servidor (OAuth, banco, LLM, token GitHub). Parsers de XML sem DTD/XXE; YAML com loader seguro; JSON com limite de profundidade/tamanho; bins e arquivos grandes ignorados com diagnóstico.
- **XSS na UI:** React escapa por padrão; `dangerouslySetInnerHTML` com conteúdo de repositório é proibido (regra de ESLint no frontend); trechos são renderizados como texto puro; sem HTML cru de Markdown; CSP e headers de segurança no deploy.
- **Configuração e segredos no snapshot:** só chaves permitidas entram nos fatos; `.env`/chaves ficam fora do contexto da IA; logs nunca guardam trechos de código, tokens ou segredos; evidência aponta path + span e o trecho é lido do snapshot sob demanda.
- **Prompt injection:** conteúdo do repositório é dado, não instrução; ferramentas da IA são read-only e limitadas; validação de citação no servidor; IA não escreve no modelo.
- **Superfície web:** autenticado por padrão; autorização no serviço (dono do projeto) com 404 para terceiro; mesma origem em produção; CSRF; rate limits; limites de fila/upload; kill switches. Detalhe do threat model, política de segredos e checklist: [seguranca.md](../qualidade/seguranca.md).
- **Testes negativos obrigatórios** para ZIP malicioso, URL inválida/SSRF, isolamento cross-user, parser com entrada hostil e prompt injection.

## Consequências

- A ingestão depende de rede apenas para GitHub (orquestrador) e baixa tarball; os analisadores continuam offline.
- A extração de ZIP e a validação de URL são código nosso, com testes próprios e catálogo de erros — mais trabalho que uma biblioteca de unzip pronta, porém controlável e auditável.
- Features que exigiriam executar build (classpath completo, anotações geradas) ficam fora do source-only; se entrarem, exigem ADR e isolamento reforçado.
- Novas linguagens/parsers herdam o mesmo contrato de worker e o mesmo threat model; qualquer exceção precisa de ADR.
- O limite de tamanho e a política de arquivo ignorado precisam aparecer na UI como diagnóstico/cobertura, não como falha silenciosa.

## Alternativas descartadas

- **`git clone` de URL arbitrária:** abre SSRF, submódulos, hooks e consumo descontrolado; tarball com allowlist é mais simples e seguro.
- **Aceitar caminho local do disco no produto:** só faz sentido em ferramenta local; na plataforma multiusuário seria acesso ao filesystem do servidor.
- **Extrair com `unzip`/biblioteca padrão sem checagem manual:** difícil de limitar zip bomb/symlink/path traversal por entrada.
- **Confiar em Content-Length, extensão do arquivo ou tipo MIME:** cabeçalhos e extensões são controlados pelo atacante.
- **Rodar build do repositório para obter classpath:** executa código não confiável e contraria o source-only.
- **Guardar trechos de código no modelo/evidência:** duplica código, aumenta exposição e desatualiza; o snapshot + span é a fonte.
