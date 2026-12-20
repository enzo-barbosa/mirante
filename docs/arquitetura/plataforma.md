---
status: ativo
dono: arquitetura
atualizado: 2026-12-20
revisar_quando: mudar autenticação, sessão, CSRF, perfis de login, ownership, API de projetos ou catálogo de erros de plataforma
---

# Arquitetura — Plataforma: contas, sessão, CSRF e projetos

Dono do contrato de **contas Google, sessão no servidor, CSRF, perfis de login, ownership e API de projetos** (F3a). A decisão está no [ADR-0008](../adr/0008-contas-fila-e-limites.md); a nomenclatura dos códigos de erro, no [ADR-0013](../adr/0013-codigos-de-erro-da-api-em-ingles.md); schema/persistência em [persistencia.md](persistencia.md); catálogo da consulta F2 em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d). Status em [estado.md](../estado.md) — ingestão, fila, limites de uso/cancelamento e UI entram em F3b–d/F4.

## 1. Fronteira

- **Contrato F3a:** login Google OIDC em produção/default; login simulado restrito a `local`/`test`; sessão no PostgreSQL via Spring Session JDBC; cookie `HttpOnly`/`SameSite=Lax`/`Secure` (fora de `local`/`test`); CSRF em cookie + header; `GET /api/auth/me`, `POST /api/auth/logout`; CRUD de projetos (limite 5/usuário); ownership em todos os endpoints `/api/runs/{runId}/**`.
- **Explicitamente fora deste contrato:** upload/ZIP/GitHub, fila/worker, estágios de execução, cancelamento, quotas de armazenamento/fila, kill switches, UI, regras e IA. Esses contratos entram em `ingestao.md` e nas seções de fila/limites deste doc nas próximas fatias; status em [estado.md](../estado.md).
- **Sem RLS, papéis administrativos ou times:** o dono do projeto é o usuário da sessão; autorização acontece no serviço.

## 2. Perfis, OAuth e configuração

- **Produção/default:** `spring.profiles.default=prod` em `application.yml`; o perfil `prod`/default usa somente Google OIDC (`application-prod.yml`). Exige `GOOGLE_CLIENT_ID` e `GOOGLE_CLIENT_SECRET` via ambiente (sem defaults, sem segredo versionado; placeholders em `.env.example`). Sem fallback para login simulado: o endpoint e o controller local não são registrados fora de `local`/`test`.
- **Local/teste:** `SPRING_PROFILES_ACTIVE=local` (ou `test` nos testes) habilita `POST /api/auth/local-login` por `@Profile({"local","test"})`; não há chamada de rede ao Google. Cookie de sessão usa `Secure=false` apenas nesses perfis, para HTTP local.
- **Google OIDC:** escopos `openid email profile`; endpoints explícitos de autorização, token, userinfo e JWK do Google em `application-prod.yml` (sem discovery de rede no boot). Login bem-sucedido redireciona para `app.auth.success-redirect-url` (default `/api/auth/me`). Falha de autenticação → 401 no envelope de erro.
- **Mapeamento de conta:** o atributo `sub` do Google é a identidade (`app_user.google_sub`, único). `email` é normalizado (trim/minúsculas) e `display_name` é opcional; login por `sub` existente atualiza email e, se enviado, nome; ausente cria `AppUser` com UUID. `google_sub` é nullable apenas para linhas legadas/testes diretos; todo login Google/local grava um `sub` (`local:<email>` no login simulado).

## 3. Sessão, cookie e CSRF

- **Sessão:** Spring Session JDBC; tabelas `spring_session`/`spring_session_attributes` na migração `V2__accounts_sessions.sql`, com `spring.session.jdbc.initialize-schema=never` (Flyway é o dono do schema). A sessão sobrevive a restart do backend; logout invalida a sessão e o cookie.
- **Cookie de sessão:** `SESSION`, `HttpOnly`, `SameSite=Lax`, `Path=/`, `Secure=true` fora de `local`/`test` (false apenas em `application-local.yml`/`application-test.yml`).
- **CSRF:** `CookieCsrfTokenRepository` emite cookie legível por JS `XSRF-TOKEN` (`SameSite=Lax`, `Path=/`, sem `HttpOnly`) e exige header `X-XSRF-TOKEN` em métodos mutantes de `/api/**`; `GET /api/auth/me` força a emissão/atualização do cookie. O único `POST` isento é `POST /api/auth/local-login`, registrado apenas em `local`/`test`. `POST /api/auth/logout` exige CSRF.
- **Logout:** somente `POST /api/auth/logout`; com CSRF válido → 204, sessão removida e cookie limpo. Sem CSRF → 403 `CSRF_INVALID`.
- **Principal:** `MiranteUserPrincipal` implementa `OAuth2User` e `Serializable` (id interno, `google_sub`, email, `display_name`), com autoridade `ROLE_USER`; é serializado na sessão JDBC.

## 4. Rotas de autenticação e usuário

| Rota | Contrato |
|---|---|
| `GET /oauth2/authorization/google` e callback `/login/oauth2/code/google` | Fluxo OAuth2/OIDC padrão do Spring Security (produção/default). |
| `GET /api/auth/me` | Autenticado → 200 `{"id","email","displayName"}` e emite/atualiza `XSRF-TOKEN`; anônimo → 401 `UNAUTHENTICATED`. |
| `POST /api/auth/logout` | Autenticado + CSRF → 204 sem corpo; sem CSRF → 403 `CSRF_INVALID`; anônimo/sem sessão em rota protegida → 401 `UNAUTHENTICATED` conforme a cadeia. |
| `POST /api/auth/local-login` | **Somente `local`/`test`.** Body `{"email","displayName"?}`; email válido é normalizado, `displayName` opcional (≤200). Retorna 200 `UserView`, cria/atualiza `app_user` por `local:<email>` e cria nova sessão (invalida sessão anterior). Ausente em produção/default. |

## 5. Projetos

| Rota | Contrato |
|---|---|
| `GET /api/projects` | Autenticado; 200 `{"items":[{"id","name","createdAt"}]}` somente do dono, em ordem estável de criação/`id`. |
| `POST /api/projects` | Body `{"name"}`; `name` sofre trim, exige 1..80 caracteres sem controle; 201 `ProjectView`. Limite de **5 projetos por usuário** (com lock da linha do usuário na criação) → 409 `PROJECT_LIMIT_REACHED`. |
| `DELETE /api/projects/{projectId}` | Dono → 204; projeto ausente ou de terceiro → 404 `PROJECT_NOT_FOUND`. A exclusão apaga em cascata no banco (snapshots/runs/modelo/artefatos/cobertura) e remove `snapshots/<snapshotId>` e `runs/<runId>` do volume após o commit; falha de volume é registrada sem detalhes e o órfão entra na limpeza da F3d. |

`createdAt` é serializado em ISO-8601 UTC. UUID inválido/JSON malformado/nome inválido → 400 `INVALID_PARAMETER`.

## 6. Ownership e isolamento

- **Runs da F2 (`/api/runs/{runId}/**`):** exigem sessão; a posse é resolvida por `analysis_run → snapshot → project.owner_id = usuário`. Run ausente **ou de terceiro** → 404 `RUN_NOT_FOUND`, antes de qualquer verificação de status ou recurso interno; dono em run existente não `succeeded` recebe 409 `RUN_NOT_SUCCEEDED`; o contrato de consulta da F2 permanece igual para o dono.
- **Projetos:** lista/criação/exclusão usam o dono da sessão; projeto de terceiro responde 404 `PROJECT_NOT_FOUND` mesmo existindo.
- **Anônimo:** `/api/**` responde 401 `UNAUTHENTICATED`; ficam públicos apenas `/actuator/health`, `/actuator/info` e, conforme o perfil, rotas de login/callback.
- **Ordem de checagem:** autenticação (filtro) → ownership (serviço) → existência/status/validação do recurso. Não há distinção observável entre recurso inexistente e de terceiro.

## 7. Erros de plataforma (ADR-0013)

Envelope `{"error":{"code":"...","message":"..."}}`; mensagens em pt-BR, códigos estáveis em inglês, sem stacktrace/SQL/fonte/segredo/cookie:

| Status | Código | Quando |
|---|---|---|
| 401 | `UNAUTHENTICATED` | `/api/**` sem sessão/autenticação; falha no login OAuth; principal inválido. |
| 403 | `CSRF_INVALID` | Token CSRF ausente/inválido em método mutante (inclui logout/projetos). |
| 403 | `FORBIDDEN` | Fallback de negação de acesso que não seja CSRF (sem papéis no MVP). |
| 400 | `INVALID_PARAMETER` | UUID/JSON/nome/limites/parâmetros obrigatórios inválidos. |
| 404 | `PROJECT_NOT_FOUND` | Projeto ausente ou de terceiro. |
| 409 | `PROJECT_LIMIT_REACHED` | Sexto projeto do mesmo usuário. |
| 404/409 | `RUN_NOT_FOUND` / `RUN_NOT_SUCCEEDED` | Contrato de consulta/ownership da F2 documentado em [persistencia.md §7](persistencia.md#7-api-http-de-consulta-f2d). |
| 500 | `INTERNAL_ERROR` | Exceção não tratada; log só com classe/requestId, sem detalhes para o cliente. |

## 8. Schema e testes críticos

- **Migração `V2__accounts_sessions.sql`:** adiciona `app_user.google_sub` com unique e cria `spring_session`/`spring_session_attributes` (schema Spring Session JDBC); `model v0`/`facts v0` não mudam.
- **`PlatformIntegrationTest`:** login local cria/atualiza `app_user` e sessão JDBC (atributos persistidos), cookie/CSRF, logout invalida sessão; projetos validam nome/limite 5, isolamento entre dois usuários, exclusão cascata + diretórios; anônimo 401 e terceiro 404 em todos os endpoints de run (dono vê 409 antes de publicar).
- **`ProductionSecurityProfileTest`:** perfil `prod` sem beans de login local, cookie `Secure`/`HttpOnly`/`SameSite=Lax`, redirect Google configurado e `/api/auth/me` anônimo 401.
- **`GoogleOAuth2UserServiceTest`:** mapeamento `sub/email/name` para conta/principal e rejeição de userinfo sem `sub`.
- **`ApiIntegrationTest`:** contrato F2 continua verde autenticado como dono; `ApiExceptionHandlerTest` cobre envelope 400/409/500.
- **JaCoCo:** bundle ≥70%, `com.mirante.api` ≥60% e `com.mirante.platform` ≥60% no `verify`.
