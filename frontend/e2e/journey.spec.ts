import { expect, test } from '@playwright/test'
import { E2E_FLOW_KEY, FINDING_KEY, FLOW_KEY, FLOW_SERVICE, RUN_ID, mockApi } from './fixtures'

test('jornada: login local → projeto → visão geral → fluxo → passo → evidência', async ({
  page,
}) => {
  const api = await mockApi(page)
  await page.goto('/')

  await expect(page).toHaveURL(/\/login$/)
  await expect(page.getByRole('heading', { name: 'Mirante' })).toBeVisible()
  await page.getByLabel('E-mail').fill('alice@example.com')
  await page.getByLabel('Nome de exibição (opcional)').fill('Alice')
  await page.getByRole('button', { name: 'Entrar no modo local' }).click()

  await expect(page.getByRole('heading', { name: 'Projetos', exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Editalux' }).click()
  await expect(page.getByRole('heading', { name: 'Editalux', exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Acompanhar análise' }).click()

  await expect(page.getByRole('heading', { name: 'Visão geral' })).toBeVisible()
  await expect(page.getByText('Cobertura da análise')).toBeVisible()
  await expect(page.getByText('Chamadas HTTP ambíguas')).toBeVisible()
  await expect(page.getByText('Chamadas HTTP não vinculadas')).toBeVisible()
  await expect(page.getByText('Componentes de UI')).toBeVisible()
  await expect(page.getByText(/escreve \(writes\) ×2/)).toBeVisible()

  await page.getByRole('link', { name: 'Fluxos' }).click()
  await expect(page.getByRole('heading', { name: 'Fluxos de operação' })).toBeVisible()
  await expect(page.getByText('2 achados').first()).toBeVisible()
  await page.getByRole('link', { name: `Abrir fluxo POST /api/orders (${FLOW_KEY})` }).click()

  await expect(page.getByRole('heading', { name: 'POST /api/orders' })).toBeVisible()
  await expect(
    page.getByRole('region', { name: 'DAG do fluxo POST /api/orders' }),
  ).toBeVisible()
  const stepList = page.getByRole('list', { name: 'Lista textual ordenada do fluxo' })
  await expect(stepList.getByRole('listitem')).toHaveCount(6)
  await expect(stepList.getByText(/Via calls · resolvida · async/)).toBeVisible()
  await expect(stepList.getByText(/Via calls · inferida/)).toBeVisible()
  await expect(stepList.getByText(/ciclo → s2/)).toBeVisible()
  await expect(page.getByText(/Fluxo truncado pelo orçamento do builder/)).toBeVisible()
  await expect(page.locator('.graph-node__finding-badge').first()).toContainText('achado')

  await page.getByRole('button', { name: 'Passo s4: place (function)' }).click()
  const panel = page.getByRole('complementary', { name: 'Painel do nó' })
  await expect(panel.getByRole('heading', { name: 'place' })).toBeVisible()
  await panel.getByRole('button', { name: /Ver trecho de/ }).click()

  const drawer = page.getByRole('complementary', { name: 'Gaveta de evidência' })
  await expect(drawer.getByLabel(/Trecho de/)).toContainText(
    'return repository.save(order);',
  )
  const url = new URL(page.url())
  expect(url.pathname).toBe(`/runs/${RUN_ID}/flows`)
  expect(url.searchParams.get('flow')).toBe(FLOW_KEY)
  expect(url.searchParams.get('step')).toBe('s4')
  expect(url.searchParams.get('evidence')).toBe('ev-1')
  expect(api.unexpected).toEqual([])
})

test('fluxo e2e exibe ponta a ponta, ramo ambíguo e folha unresolved', async ({ page }) => {
  const api = await mockApi(page, { authenticated: true })
  await page.goto(`/runs/${RUN_ID}/flows?flow=${encodeURIComponent(E2E_FLOW_KEY)}`)

  await expect(page.getByRole('heading', { name: 'OrderCard' })).toBeVisible()
  await expect(page.getByText('Fluxo Ponta a ponta')).toBeVisible()
  await expect(page.getByRole('region', { name: 'DAG do fluxo OrderCard' })).toBeVisible()
  const stepList = page.getByRole('list', { name: 'Lista textual ordenada do fluxo' })
  await expect(stepList.getByRole('listitem')).toHaveCount(3)
  await expect(stepList.getByText(/Via http_calls · inferida/)).toBeVisible()
  await expect(stepList.getByText(/Via http_calls · direta/)).toBeVisible()
  await expect(stepList.getByText(/ramificação 1/)).toBeVisible()
  await expect(stepList.getByText(/GET \/api\/missing/)).toBeVisible()
  expect(api.unexpected).toEqual([])
})

test('deep link de fluxo restaura painéis, recarrega e mantém foco/teclado na busca', async ({
  page,
}) => {
  const api = await mockApi(page, { authenticated: true })
  const deepLink = `/runs/${RUN_ID}/flows?flow=${encodeURIComponent(
    FLOW_KEY,
  )}&step=s2&evidence=ev-1`
  await page.goto(deepLink)

  await expect(page.getByRole('heading', { name: 'POST /api/orders' })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Painel do nó' })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Gaveta de evidência' })).toContainText(
    'public Order place(Order order) {',
  )
  expect(page.url()).toContain(deepLink)

  await page.reload()
  await expect(page.getByRole('heading', { name: 'POST /api/orders' })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Painel do nó' })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Gaveta de evidência' })).toContainText(
    'public Order place(Order order) {',
  )

  const trigger = page.getByRole('button', { name: /Buscar no modelo/ })
  await trigger.click()
  const dialog = page.getByRole('dialog', { name: 'Busca global no modelo' })
  await expect(dialog).toBeVisible()
  const input = dialog.getByLabel('Termo de busca')
  await expect(input).toBeFocused()
  await input.press('Tab')
  await expect(dialog.getByRole('button', { name: 'Buscar' })).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(dialog.getByRole('button', { name: 'Fechar busca' })).toBeFocused()
  await page.keyboard.press('Tab')
  await expect(input).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(trigger).toBeFocused()
  expect(api.unexpected).toEqual([])
})
test('achados: lista → detalhe → evidência → deep link → âncora de nó', async ({ page }) => {
  const api = await mockApi(page, { authenticated: true })
  await page.goto(`/runs/${RUN_ID}/findings`)

  await expect(page.getByRole('heading', { name: 'Achados', exact: true })).toBeVisible()
  const list = page.getByRole('list', { name: 'Lista de achados' })
  await expect(list.getByRole('listitem')).toHaveCount(2)
  await list.getByRole('link', { name: /Abrir achado Endpoint de coleção/ }).click()

  const detail = page.getByRole('complementary', { name: 'Detalhe do achado' })
  await expect(detail).toContainText('Endpoint de coleção sem paginação ou limite')
  await expect(detail).toContainText('Padrão de risco')
  await expect(detail).toContainText('Confiança Alta')
  await expect(detail).toContainText('O endpoint expõe uma coleção sem parâmetro de paginação/limite.')
  await expect(detail).toContainText('Meça volume, tempo e tamanho da resposta')
  await expect(detail).toContainText('Adicionar paginação com limite máximo e ordenação estável.')
  await expect(detail).toContainText('Mudança de contrato impacta clientes existentes.')
  await expect(detail).toContainText('Se a tabela tiver tamanho comprovadamente limitado.')
  await expect(detail).toContainText('endpointKey')
  await expect(detail.getByRole('link', { name: `Ver fluxo ${FLOW_KEY}` })).toHaveAttribute(
    'href',
    `/runs/${RUN_ID}/flows?flow=${encodeURIComponent(FLOW_KEY)}`,
  )
  let url = new URL(page.url())
  expect(url.pathname).toBe(`/runs/${RUN_ID}/findings`)
  expect(url.searchParams.get('finding')).toBe(FINDING_KEY)

  await detail.getByRole('button', { name: 'Ver trecho da evidência ev-1' }).click()
  const drawer = page.getByRole('complementary', { name: 'Gaveta de evidência' })
  await expect(drawer).toContainText('return repository.save(order);')
  url = new URL(page.url())
  expect(url.searchParams.get('evidence')).toBe('ev-1')

  await page.reload()
  await expect(page.getByRole('complementary', { name: 'Detalhe do achado' })).toContainText(
    'Endpoint de coleção sem paginação ou limite',
  )
  await expect(page.getByRole('complementary', { name: 'Gaveta de evidência' })).toContainText(
    'return repository.save(order);',
  )

  await page.getByRole('link', { name: `Ver nó ${FLOW_SERVICE}` }).click()
  await expect(page).toHaveURL(/\/runs\/11112222-3333-4444-5555-666677778888\/architecture/)
  await expect(page.getByRole('complementary', { name: 'Painel do nó' })).toContainText(
    'place',
  )
    const panelUrl = new URL(page.url())
    expect(panelUrl.searchParams.get('view')).toBe('explore')
    expect(panelUrl.searchParams.get('node')).toBe(FLOW_SERVICE)
    expect(api.unexpected).toEqual([])
  })

test('IA: consentimento → explicação → citação → evidência → pergunta livre', async ({
  page,
}) => {
  const api = await mockApi(page, { authenticated: true })
  await page.goto(`/runs/${RUN_ID}/findings`)

  const list = page.getByRole('list', { name: 'Lista de achados' })
  await list.getByRole('link', { name: /Abrir achado Endpoint de coleção/ }).click()
  const detail = page.getByRole('complementary', { name: 'Detalhe do achado' })
  await detail.getByRole('link', { name: /Explicar achado .* com IA/ }).click()

  await expect(page.getByRole('heading', { name: 'IA — explicações e perguntas' })).toBeVisible()
  await expect(page.getByText('provedor-sintetico').first()).toBeVisible()
  let url = new URL(page.url())
  expect(url.pathname).toBe(`/runs/${RUN_ID}/ai`)
  expect(url.searchParams.get('targetKind')).toBe('finding')
  expect(url.searchParams.get('targetKey')).toBe(FINDING_KEY)

  const generate = page.getByRole('button', { name: 'Gerar explicação' })
  await expect(generate).toBeDisabled()
  const consent = page.getByRole('checkbox', { name: /Autorizo o envio/ })
  await consent.check()
  await expect(generate).toBeEnabled()
  await generate.click()

  await expect(page.getByRole('heading', { name: 'Explicação do Achado' })).toBeVisible()
  await expect(page.getByRole('note')).toContainText('não um fato determinístico')
  await expect(
    page.getByText('O achado aponta uma coleção sem paginação demonstrável.'),
  ).toBeVisible()
  await expect(consent).not.toBeChecked()

  await page.getByRole('button', { name: 'Ver trecho da evidência ev-1' }).click()
  const drawer = page.getByRole('complementary', { name: 'Gaveta de evidência' })
  await expect(drawer.getByLabel(/Trecho de/)).toContainText('return repository.save(order);')
  url = new URL(page.url())
  expect(url.searchParams.get('evidence')).toBe('ev-1')
  expect(url.searchParams.get('targetKey')).toBe(FINDING_KEY)
  await drawer.getByRole('button', { name: 'Fechar evidência' }).click()

  await page.getByLabel('Pergunta sobre a análise').fill('O que a operação faz?')
  const ask = page.getByRole('button', { name: 'Perguntar à IA' })
  await expect(ask).toBeDisabled()
  await consent.check()
  await expect(ask).toBeEnabled()
  await ask.click()

  await expect(page.getByRole('heading', { name: 'Resposta à pergunta' })).toBeVisible()
  await expect(page.getByText('A operação persiste o pedido no repositório.')).toBeVisible()
  await expect(consent).not.toBeChecked()
  url = new URL(page.url())
  expect(url.search).not.toContain('O que a operação faz')
  expect(url.searchParams.get('question')).toBeNull()
  expect(
    api.requests.filter(
      (request) =>
        request.startsWith('POST ') &&
        (request.includes('/explanations') || request.includes('/questions')),
    ),
  ).toHaveLength(2)
  expect(api.unexpected).toEqual([])
})

test('deep link de IA restaura alvo e evidência sem gerar automaticamente', async ({
  page,
}) => {
  const api = await mockApi(page, { authenticated: true })
  const deepLink = `/runs/${RUN_ID}/ai?targetKind=finding&targetKey=${encodeURIComponent(
    FINDING_KEY,
  )}&evidence=ev-1`
  await page.goto(deepLink)

  await expect(page.getByRole('heading', { name: 'IA — explicações e perguntas' })).toBeVisible()
  await expect(page.getByText(/Alvo selecionado/)).toContainText(FINDING_KEY)
  await expect(
    page.getByRole('complementary', { name: 'Gaveta de evidência' }).getByLabel(/Trecho de/),
  ).toContainText('return repository.save(order);')
  await expect(page.getByRole('heading', { name: /Explicação do/ })).toHaveCount(0)
  expect(api.requests.filter((request) => request.startsWith('POST '))).toEqual([])

  await page.reload()
  await expect(page.getByRole('heading', { name: 'IA — explicações e perguntas' })).toBeVisible()
  await expect(page.getByRole('checkbox', { name: /Autorizo o envio/ })).toBeVisible()
  await expect(page.getByText(/Alvo selecionado/)).toContainText(FINDING_KEY)
  await expect(page.getByRole('heading', { name: /Explicação do/ })).toHaveCount(0)
  expect(api.requests.filter((request) => request.startsWith('POST '))).toEqual([])
  expect(api.unexpected).toEqual([])
})
