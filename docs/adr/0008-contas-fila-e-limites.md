# ADR-0008 — Contas, fila e limites da plataforma

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0001](0001-modelo-uso-e-escopo.md) · [ADR-0005](0005-persistencia-e-consulta.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [seguranca.md](../qualidade/seguranca.md)
- **Revisar quando:** aparecerem usuários sem Google, abuso de recursos, necessidade de times/papéis, ou a VPS precisar de nova calibração de limites.

## Contexto

A plataforma será pública, multiusuário e compartilhará a VPS com a Editalux em produção. É projeto de portfólio, sem billing, sem equipe de operação e sem intenção comercial: autenticação e controles devem ser bons o suficiente para serem seguros e demonstráveis, sem virar um SaaS. Cadastro-abuso, análise pesada concorrente e custo de IA são os riscos operacionais concretos.

## Decisão

- **Login só com Google (OIDC)** via Spring Security `oauth2Login` (escopos `openid email profile`; sem acesso a repositórios nem refresh token). Primeiro login cria `app_user` (`google_sub` único, e-mail, nome, timestamps). Sem senha, verificação/reset por e-mail, SMTP ou magic link.
- **Sessão no servidor** com Spring Session JDBC (sobrevive a restart do container); cookie `HttpOnly`, `Secure` em produção, `SameSite=Lax`; logout por `POST`; **CSRF** token em cookie + header nos métodos mutantes; mesma origem em produção (sem CORS aberto), proxy do Vite em dev. Roles/admin não existem: `app_user` é dono de projetos; desligar recursos é flag de ambiente.
- **Em dev/teste**, login simulado apenas em perfil `local`/teste, nunca habilitável em produção; testes de integração usam autenticação de teste; E2E usa fixture de sessão.
- **Fila no banco (`analysis_run`), sem broker:** `status` `queued → running → succeeded | failed | cancelled`; estágios `ingesting → parsing → correlating → applying_rules → publishing`. Worker único reivindica o próximo com `FOR UPDATE SKIP LOCKED`, grava heartbeat; ao subir, run preso em `running` vira `failed` com `ANALISE_INTERROMPIDA` (artefatos parciais limpos); cancelamento em `queued` é imediato e em `running` sinaliza, mata o subprocesso e termina `cancelled`.
- **Limites iniciais (calibráveis, num único bloco de configuração documentado):**
  - 1 análise executando no total; 1 análise ativa (fila ou execução) por usuário; fila global máxima 10 (acima → 429 `FILA_CHEIA`); 5 projetos por usuário.
  - Fonte: ZIP comprimido ≤ 10 MB; tarball GitHub ≤ 20 MB; extraído ≤ 50 MB e ≤ 10.000 arquivos; arquivo individual > 2 MB é ignorado com diagnóstico; razão de compressão ≤ 100:1 por entrada e total.
  - Execução: JVM `-Xmx768m`; Node `--max-old-space-size=512`; tempo total de análise ≤ 5 min; arquivos acima do limite ignorados e contabilizados.
  - Armazenamento ~250 MB por usuário (snapshots + artefatos contados antes de aceitar); runs falhos/cancelados/temporários removidos em 24 h; workspace temporário apagado ao fim do run.
  - IA desligada por padrão; quotas e orçamento próprios detalhados em F7 (ADR-0007).
- **Kill switches por ambiente:** `app.ingestion.enabled` e `app.ai.enabled`.
- **Exclusão e retenção:** excluir projeto apaga em cascata no banco e remove diretórios do volume pela aplicação; job de limpeza de órfãos varre temporários e falhos expirados. Excluir conta não faz parte do MVP; o cascade por dono deixa isso trivial depois.
- **Sem RLS, sem painel admin, sem times/organizações/planos no MVP.**

## Consequências

- O produto não depende de provedor de e-mail nem de senhas; o cadastro é o login Google e a superfície de autenticação é menor. Usuários sem conta Google ficam de fora do MVP.
- Spring Session JDBC adiciona tabelas de sessão; o logout e a expiração seguem o padrão do Spring Security.
- A fila justa por usuário evita que um usuário monopolize a VPS; limites fixos protegem a Editalux e podem ser ajustados por configuração sem mudar código.
- O login simulado de dev/teste precisa ficar inacessível em produção (teste e revisão de configuração).
- Exclusão de dados exige coordenar banco e volume; a limpeza de órfãos cobre falhas parciais.

## Alternativas descartadas

- **E-mail + senha (ou híbrido Google + senha):** exigiria SMTP/domínio, verificação, reset, hash e mais rate limit; a Editalux já cobre esse fluxo no portfólio.
- **Magic link:** continua dependendo de entregabilidade de e-mail e adiciona tokens e UX extra.
- **Redis/Celery/broker de fila:** sem necessidade para um worker e uma VPS; Postgres com `SKIP LOCKED` basta.
- **Painel admin e papéis:** flags de ambiente resolvem o MVP; papéis entram se houver operadores além do dono.
- **Cotas por plano/billing:** não há planos nem cobrança (ADR-0001).
- **RLS no banco:** mais uma peça para depurar com pool; serviço + testes cross-user cobrem o MVP; pode entrar como endurecimento.
- **Deletar automaticamente runs bem-sucedidos ao estourar quota:** surpreende o usuário; preferimos barrar antes e pedir exclusão manual.
