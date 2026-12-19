# ADR-0003 — Arquitetura modular e workers de análise

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0002](0002-stack-e-empacotamento.md) · [ADR-0004](0004-modelo-arquitetural-e-evidencia.md) · [ADR-0005](0005-persistencia-e-consulta.md) · [ADR-0007](0007-camada-ia-e-recuperacao.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md)
- **Revisar quando:** o spike de F1 mudar a biblioteca/estratégia de parsing; uma nova linguagem exigir worker próprio; ou o isolamento de subprocesso se mostrar insuficiente frente ao threat model.

## Contexto

É preciso extrair estrutura e relações de Java/Spring, React/TS e SQL com precisão semântica, sem executar o projeto analisado e sem gastar tokens de LLM em parsing. O código analisado é não confiável. A equipe é uma pessoa e a operação é uma VPS compartilhada com a Editalux. Um grafo de dependências puramente sintático (tree-sitter) não resolve chamadas, injeção, dispatch por interface nem wrapper HTTP; um monólito que roda tudo no mesmo processo simplifica, mas mistura domínios e expõe o servidor ao parser de terceiros.

## Decisão

- **Monólito modular Spring Boot** como orquestrador: API REST, contas/sessão, fila no banco (`analysis_run`), ingestão, validação de contratos, correlação, persistência, regras e orquestração da IA. Sem microsserviços, sem broker externo.
- **Workers de linguagem como subprocessos CLI isolados**, sem estado, invocados pelo orquestrador com `input = snapshot somente leitura` e `output = facts.json` validado contra schema versionado:
  - **Worker Java** (F2): Java/Spring, SQL/Flyway e configuração/manifestos (Maven/YAML/properties). Biblioteca de parsing decidida por **spike em F1** entre JavaParser + SymbolSolver (source-only) e Eclipse JDT, com ADR próprio.
  - **Worker TS** (F5): TypeScript Compiler API (direto ou `ts-morph`) usando o `tsconfig` do projeto, **sem** rodar `tsc`/`npm` do repositório.
- **Análise source-only no MVP:** sem executar build, instalar dependências, resolver classpath pela rede ou rodar annotation processors; sem rede e sem segredos do servidor no ambiente dos workers.
- **Fatos são artefatos imutáveis** no volume do run (`facts.json`, com hash/versão); a correlação transforma fatos em modelo canônico. Guardar fatos permite re-correlacionar/reaplicar regras sem reparsear.
- **Todo o restante (correlação, fluxos, persistência, regras, IA) roda no backend Java**, sobre fatos normalizados.
- **Determinismo:** mesma entrada + mesma versão de worker = mesma saída (ordenação estável, caminhos relativos, sem relógio/aleatório). Limites e isolamento detalhados em [ADR-0008](0008-contas-fila-e-limites.md), [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) e [seguranca.md](../qualidade/seguranca.md).

## Consequências

- Existe um contrato de fatos versionado por linguagem e um formato de invocação de worker; ambos nascem em F1/F2 (`analisadores.md`) e são validados por testes.
- O orquestrador gerencia processos filhos, timeout, cancelamento, memória e limpeza; a imagem final tem JRE 21 + Node 24 (ADR-0002).
- Precisão depende do spike de F1; o que não for resolvido aparece como `unresolved` e entra na cobertura, nunca é adivinhado.
- O modelo fica desacoplado do parser: trocar JavaParser por JDT (ou adicionar outra linguagem) troca o worker, não o backend.
- Sem executar build, anotações e chamadas externas de bibliotecas são reconhecidas por nome/source roots no MVP; classpath fica como opção futura com ADR.

## Alternativas descartadas

- **Runtime único Java + tree-sitter para TS:** perde resolução de módulos/tipos, vínculo com services e detecção de wrapper HTTP no frontend.
- **Tree-sitter para tudo:** rápido e multi-linguagem, mas puramente sintático; toda relação viraria heurística frágil.
- **Orquestrador em Node/TS com worker Java:** abandona o domínio Spring/Java sem eliminar o segundo runtime.
- **Tudo em processo único:** sem isolamento de memória/tempo para código não confiável e sem fronteira clara de contrato.
- **Executar Maven/build do repositório para obter classpath/semântica:** vetado por segurança e custo; fora do source-only do MVP.
- **Extração de fatos via LLM:** caro, não determinístico e inadequado para evidência; LLM só interpreta (ADR-0007).
