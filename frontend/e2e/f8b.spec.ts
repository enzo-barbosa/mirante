import { expect, test } from '@playwright/test'
import { mockApi } from './fixtures'

test('tema claro/escuro/sistema persiste e é aplicado antes do render', async ({ page }) => {
  await mockApi(page)
  await page.goto('/')
  await expect(page).toHaveURL(/\/login$/)

  const theme = page.getByLabel('Tema')
  await expect(theme).toHaveValue('system')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')

  await theme.selectOption('dark')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  expect(await page.evaluate(() => localStorage.getItem('mirante.theme'))).toBe('dark')

  await page.reload()
  await expect(page.getByLabel('Tema')).toHaveValue('dark')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

  await page.getByLabel('Tema').selectOption('light')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  await page.reload()
  await expect(page.getByLabel('Tema')).toHaveValue('light')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')

  await page.getByLabel('Tema').selectOption('system')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  expect(await page.evaluate(() => localStorage.getItem('mirante.theme'))).toBeNull()
})

test('shell, dashboard e projeto redesenhados preservam estados e confirmação de exclusão', async ({
  page,
}) => {
  const api = await mockApi(page, { authenticated: true })
  await page.goto('/')

  await expect(page.getByRole('heading', { name: 'Projetos', exact: true })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Mirante — Projetos' })).toBeVisible()
  await expect(page.getByLabel('Tema')).toHaveValue('system')
  await expect(page.getByRole('progressbar', { name: 'Uso de projetos' })).toHaveAttribute(
    'aria-valuenow',
    '20',
  )

  await page.getByRole('button', { name: 'Excluir' }).click()
  const dialog = page.getByRole('dialog', { name: 'Excluir projeto' })
  await expect(dialog).toContainText('Editalux')
  await dialog.getByRole('button', { name: 'Cancelar' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('link', { name: 'Editalux' })).toBeVisible()

  await page.getByRole('link', { name: 'Editalux' }).click()
  await expect(page.getByRole('heading', { name: 'Editalux', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Nova análise' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Análises e snapshots' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Acompanhar análise' })).toBeVisible()
  await expect(page.getByLabel('URL do repositório')).toBeVisible()
  expect(api.unexpected).toEqual([])
})
