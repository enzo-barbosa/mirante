import { expect, test } from '@playwright/test'
import { E2E_FLOW_KEY, FLOW_KEY, RUN_ID, mockApi } from './fixtures'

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
