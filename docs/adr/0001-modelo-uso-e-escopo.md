# ADR-0001 — Modelo de uso e escopo do produto

- **Status:** Aceita
- **Data:** 2026-12-19
- **Decisores:** owner do produto
- **Relacionados:** [ADR-0008](0008-contas-fila-e-limites.md) · [ADR-0009](0009-ingestao-e-codigo-nao-confiavel.md) · [ADR-0011](0011-metodo-desenvolvimento-e-documentacao.md) · [produto.md](../produto.md)
- **Revisar quando:** o objetivo deixar de ser portfólio pessoal, aparecer necessidade de times/organizações ou de operação comercial.

## Contexto

O projeto é pessoal, de aprendizado e portfólio profissional; não há intenção de comercializar, cobrar ou virar SaaS. Ainda assim, a experiência de portfólio pede um sistema real, no ar, com contas e dados de usuários, e o método de desenvolvimento assistido por IA precisa de um projeto concreto para se provar.

## Decisão

- **Plataforma web multiusuário de workspace único:** cada usuário tem conta e é dono dos próprios projetos; não existem times, organizações, papéis, planos, cobrança ou multi-tenancy.
- **Ingestão:** arquivo ZIP e repositório **público do GitHub**; sem caminho local de disco como fonte no produto e sem repositório privado no MVP.
- **Publicação:** instância na VPS que já hospeda a Editalux, em projeto Compose, rede, volume, banco e subdomínio próprios; limites de recurso para não afetar a produção da Editalux.
- **IA e análise:** o produto é cobaia do método de [ADR-0011](0011-metodo-desenvolvimento-e-documentacao.md); o método é o ativo transferível, mas só se valida e se corrige neste projeto. Não construímos um kit genérico antes de validar aqui.
- **Escopo funcional:** ver [produto.md](../produto.md) (perímetro do MVP) e [roadmap.md](../roadmap.md) (fases).

## Consequências

- Não há login por e-mail/senha, SMTP, billing, onboarding comercial ou painel administrativo; o cadastro acontece no primeiro login Google.
- Autenticação, propriedade, fila, limites e segurança de código não confiável são obrigatórios antes de abrir ao público (F3/F8).
- A VPS compartilhada exige fila única, uma análise por vez e limites explícitos; não há promessa de escala.
- O projeto serve como validação do método e do portfólio; decisões de arquitetura e processo precisam ser registradas para serem reutilizáveis depois.

## Alternativas descartadas

- **Ferramenta local single-operator + vitrine read-only:** mais simples, mas não exercita contas, ingestão de terceiros, fila e limites — parte relevante do portfólio e do problema real.
- **SaaS multi-tenant com planos e cobrança:** adiciona isolamento organizacional, billing, compliance e custo sem relação com o objetivo declarado.
- **Aplicativo desktop ou CLI como interface principal:** não entrega a visualização interativa nem o exercício web; CLI pode existir depois como subproduto do núcleo desacoplado, sem virar escopo agora.
- **Construir primeiro um kit/template genérico do método:** método sem projeto real é especulação; a extração do kit só depois de validado.
