## Tarefa

Closes #

## O que mudou

<!-- Resumo objetivo; o "porquê" estrutural está no ADR ou no doc dono. -->

## Delta de documentação

- Doc dono:
- `docs/estado.md`:
- `docs/glossario.md`:
- ADR:

## Evidências (comandos, resultados reais e checks do CI)

```text
./scripts/gate-local.sh
...
```

## Checklist (DoD — docs/processo.md)

> Revisão e merge são do dono do repositório. O agente que abriu o PR para aqui e não executa merge (`docs/processo.md` § 6).

- [ ] Gate local verde (`./scripts/gate-local.sh`) e CI do PR verde (checks obrigatórios)
- [ ] Teste de regressão, ou fixtures positivas/negativas, para o comportamento novo
- [ ] Contrato atualizado no doc dono no mesmo PR
- [ ] `docs/estado.md` atualizado
- [ ] Glossário atualizado se termo novo; ADR se decisão estrutural
- [ ] Sem segredos; sem log de sessão/execução de IA
- [ ] Escopo respeitado; achados laterais fora do escopo viraram issue
- [ ] Commits atômicos em Conventional Commits (inglês, imperativo)

## Lacunas e riscos conhecidos

<!-- O que ficou de fora, o que ainda não foi verificado, próximo passo. -->
