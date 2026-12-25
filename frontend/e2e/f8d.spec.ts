import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
import { FINDING_KEY, RUN_ID, mockApi } from './fixtures'

async function expectNoHorizontalOverflow(page: Page) {
  const metrics = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    innerWidth: window.innerWidth,
  }))
  expect(metrics.scrollWidth).toBeLessThanOrEqual(metrics.innerWidth + 1)
}

test('mobile: skip link, achados → detalhe → evidência → IA sem overflow horizontal', async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const api = await mockApi(page, { authenticated: true })
  await page.goto(`/runs/${RUN_ID}/findings`)

  await expect(page.getByRole('heading', { name: 'Achados', exact: true })).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.keyboard.press('Tab')
  const skipLink = page.locator('.skip-link')
  await expect(skipLink).toBeFocused()
  await expect(skipLink).toBeVisible()
  await skipLink.press('Enter')
  await expect(page).toHaveURL(/#conteudo/)

  await page.getByRole('link', { name: /Abrir achado Endpoint de coleção/ }).click()
  const detail = page.getByRole('complementary', { name: 'Detalhe do achado' })
  await expect(detail).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await detail.getByRole('button', { name: 'Ver trecho da evidência ev-1' }).click()
  const drawer = page.getByRole('complementary', { name: 'Gaveta de evidência' })
  await expect(drawer).toBeVisible()
  await expect(drawer.getByLabel(/Trecho de/)).toContainText('return repository.save(order);')
  await expectNoHorizontalOverflow(page)
  await drawer.getByRole('button', { name: 'Fechar evidência' }).click()

  await detail.getByRole('link', { name: /Explicar achado .* com IA/ }).click()
  await expect(page.getByRole('heading', { name: 'IA — explicações e perguntas' })).toBeVisible()
  await expect(page.getByText(/Alvo selecionado/)).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.getByRole('checkbox', { name: /Autorizo o envio/ }).check()
  await page.getByRole('button', { name: 'Gerar explicação' }).click()
  await expect(page.getByRole('heading', { name: 'Explicação do Achado' })).toBeVisible()
  await expect(page.getByRole('note')).toContainText('não um fato determinístico')
  await expect(page.getByText('O achado aponta uma coleção sem paginação demonstrável.')).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.getByLabel('Pergunta sobre a análise').fill('O que a operação faz?')
  await page.getByRole('checkbox', { name: /Autorizo o envio/ }).check()
  await page.getByRole('button', { name: 'Perguntar à IA' }).click()
  await expect(page.getByRole('heading', { name: 'Resposta à pergunta' })).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.setViewportSize({ width: 768, height: 900 })
  await expectNoHorizontalOverflow(page)

  const url = new URL(page.url())
  expect(url.searchParams.get('targetKind')).toBe('finding')
  expect(url.searchParams.get('targetKey')).toBe(FINDING_KEY)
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

test('viewport estreito: achados, evidência e IA em deep link permanecem sem overflow', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 720 })
  const api = await mockApi(page, { authenticated: true })
  await page.goto(
    `/runs/${RUN_ID}/findings?finding=${encodeURIComponent(FINDING_KEY)}&evidence=ev-1`,
  )

  await expect(page.getByRole('heading', { name: 'Achados', exact: true })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Detalhe do achado' })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Gaveta de evidência' })).toBeVisible()
  await expectNoHorizontalOverflow(page)

  await page.goto(
    `/runs/${RUN_ID}/ai?targetKind=finding&targetKey=${encodeURIComponent(
      FINDING_KEY,
    )}&evidence=ev-1`,
  )
  await expect(page.getByRole('heading', { name: 'IA — explicações e perguntas' })).toBeVisible()
  await expect(page.getByRole('checkbox', { name: /Autorizo o envio/ })).toBeVisible()
  await expect(page.getByRole('complementary', { name: 'Gaveta de evidência' })).toBeVisible()
  await expectNoHorizontalOverflow(page)
  expect(
    api.requests.filter(
      (request) =>
        request.startsWith('POST ') &&
        (request.includes('/explanations') || request.includes('/questions')),
    ),
  ).toHaveLength(0)
  expect(api.unexpected).toEqual([])
})
