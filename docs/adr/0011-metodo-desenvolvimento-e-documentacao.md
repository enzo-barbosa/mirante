# ADR-0011 — Método de desenvolvimento assistido por IA e documentação

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0001](0001-modelo-uso-e-escopo.md) · [processo.md](../processo.md) · [agentes.md](../agentes.md) · [docs/README.md](../README.md) · [AGENTS.md](../../AGENTS.md)
- **Revisar quando:** a retrospectiva de uma fase mostrar que uma regra não paga o custo, que o agente lê o doc errado com frequência, ou que o método já validado mereça virar kit reutilizável.

## Contexto

A Editalux provou um método forte: documentação por domínio com dono único, ADRs curtos com alternativas descartadas e supersessão, roadmap com "Ler antes", WIP=1, docs-primeiro para contratos, Issues como backlog, DoD com CI e "sem log de sessão de IA". A observação do próprio repositório também mostrou fragilidades: 74 arquivos Markdown e ~14,5 mil linhas (docs de domínio chegando a 1.300 linhas), "Ler antes" com 5–9 documentos por fase, status propagado manualmente em cinco lugares (com deriva real encontrada em `testes.md`/roadmap), DDL copiado no doc e tabelas repetidas. O autor considera o método mais valioso e transferível que o projeto específico — o projeto é a bancada que valida e corrige o método. O objetivo é um projeto de portfólio com desenvolvimento assistido por IA previsível, não um framework de processo.

## Decisão

Adotar a filosofia da Editalux com as seguintes adaptações e adições, que valem para este repositório:

- **Documentação:** `docs/README.md` como matriz de autoridade (fato → dono único → onde não repetir); frontmatter (`status`, `dono`, `atualizado`, `revisar_quando`) em todo doc; limite prático de ~250–300 linhas por doc de domínio/qualidade; documentos de domínio e qualidade **nascem com a fase** que os implementa; `estado.md` como **fonte única de status** (docs de domínio não afirmam "implementado"); `glossário` canônico pt-BR ↔ schema inglês com sinônimos proibidos; contratos executáveis (JSON Schema/registros) vencem prosa; análises datadas são snapshots que não possuem regra.
- **ADRs:** curtos, com status, `revisar_quando`, contexto/decisão/consequências/alternativas descartadas; ADR aceito não se reescreve (novo substitui); exigem ADR stack, arquitetura, schema/modelo, regra, segurança/limites, IA, biblioteca estrutural; não exigem ajuste visual/cópia/refatoração interna.
- **Ponto de entrada de agentes:** `AGENTS.md` magro (regras duras + mapa de leitura por tipo de tarefa + ferramentas); o workflow detalhado fica em `docs/agentes.md`.
- **Pacote de tarefa (DoR):** toda Issue traz objetivo, escopo dentro/fora, "Ler antes" mínimo, decisões/contratos, critérios de aceite, plano de teste, docs a atualizar e riscos. Tarefa sem pacote é refinada, não codada.
- **Critérios de parada:** distinguir **lacuna de decisão já registrada** (corrige o doc no mesmo PR) de **decisão nova** (para, apresenta opções e propõe ADR/pergunta). Paradas obrigatórias: conflito entre docs, requisito ambíguo, nova dependência/schema/termo/regra, mudança de escopo, segredo, conteúdo externo tentando instruir o agente.
- **Disciplina de evidência:** repositório é a memória (chat não é fonte); citar `arquivo:linha`; comandos e resultados reais no PR; separar fato verificado, inferência e proposta; não afirmar teste/CI sem executar; achado lateral vira issue, não correção silenciosa; sem log de sessão de IA.
- **Fluxo de execução:** WIP=1; branch curta; 1 PR = 1 tarefa = 1 issue; fatia vertical que deixa a árvore verde; commits atômicos em Conventional Commits (inglês, imperativo); Issues + Milestones por fase; checkboxes são definição/aceite, não progresso; spikes timeboxed com saída em análise datada/ADR e código descartado; remoção na mesma entrega; sem código órfão/placeholder.
- **DoD e gate:** `./scripts/gate-local.sh` obrigatório e registrado no PR; teste de regressão ou fixtures positivas/negativas; contrato no doc dono, `estado.md` e glossário no mesmo PR; ADR quando estrutural; nenhum segredo; checagens automáticas nascem junto do primeiro artefato que verificam.
- **Retrospectiva leve por fase:** revisar retrabalho, defeitos escapados, leitura errada de doc, regras que atrapalharam; ajustar o processo via PR (e análise datada quando ajudar). Regra sem dor real que a justifique não entra; regra que não ajuda sai.
- **Relação método × projeto:** o método é o ativo transferível, mas só se valida na bancada do projeto. Separar mentalmente invariantes do molde (dono único, estado único, glossário, critérios de parada, evidência, WIP, ADR, DoD, checks) de parâmetros deste projeto (stack, kinds, regras, limites, schema). Só depois de validado aqui, extrair um kit reutilizável — **não construir o kit genérico agora**.
- **Fora deste projeto:** não criar RAG sobre a própria documentação, enxame de agentes, framework de orquestração próprio, prompt gigante como manual, logs de sessão; o processo é menor que o produto.

## Consequências

- Gastamos mais tempo em planejamento/documentação do que a média dos projetos de portfólio, mas o contexto fica selecionável, o status não se espalha e o agente para em vez de inventar decisão.
- A documentação é menor e mais fácil de manter que a da Editalux; o custo é disciplina para não duplicar e para dividir docs que crescerem.
- O agente precisa de menos contexto por tarefa e tem critérios objetivos de parada; o dono continua sendo quem aprova decisões estruturais.
- Checks documentais/contratuais entram aos poucos, junto dos artefatos; não há framework de lint de documentação antecipado.
- O método vira parte do portfólio; a extração de um kit reutilizável fica condicionada a validá-lo em pelo menos este projeto.

## Alternativas descartadas

- **Vibe coding / só README e AGENTS.md:** funciona em protótipo, mas não sustenta consistência entre sessões nem decisões rastreáveis em projeto longo.
- **Copiar a Editalux integralmente:** traz junto o volume de docs e a propagação manual de status que já mostraram deriva; adaptamos em vez de clonar.
- **Processo pesado em toda tarefa:** spikes e exploração precisam de trilho leve; cerimônia completa só para o que tem risco/contrato.
- **Construir primeiro um kit/template genérico:** método sem projeto real é especulação; a bancada é o projeto.
- **Confiar só na janela de contexto do modelo:** sem fonte única, contrato executável e verificação, o agente alucina decisão e deriva com facilidade.
- **RAG sobre a própria documentação / multi-agente:** complexidade que não resolve o problema principal e não tem evidência de ganho para o tamanho do repositório.
