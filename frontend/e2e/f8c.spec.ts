import { expect, test } from '@playwright/test'
import type { Page, Route } from '@playwright/test'
import { MODULE_KEY, RUN_ID } from './fixtures'

const USER = { id: 'u1', email: 'alice@example.com', displayName: 'Alice' }
const STATUS = {
  runId: RUN_ID,
  status: 'succeeded',
  stage: 'published',
  progress: 100,
  error: null,
  createdAt: '2026-12-20T12:00:00Z',
  startedAt: '2026-12-20T12:00:01Z',
  finishedAt: '2026-12-20T12:00:02Z',
  updatedAt: '2026-12-20T12:00:02Z',
}

function json(route: Route, status: number, body: unknown) {
  return route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
}

function summary() {
  return {
    ...STATUS,
    versions: { modelVersion: 'v0' },
    summary: { nodes: 45, edges: 45, flows: 0 },
    coverage: {
      metrics: {
        'model.nodes': 45,
        'model.edges': 45,
        'model.flows': 0,
        'model.findings': 0,
      },
    },
  }
}

function node(key: string, kind: string, name: string, layer: string) {
  return { key, kind, name, qualifiedName: name, layer }
}

function totals(nodes: number) {
  return {
    nodes,
    types: 0,
    functions: 0,
    endpoints: 0,
    tables: 0,
    externalServices: 0,
    unresolved: 0,
  }
}

async function mockRunApi(
  page: Page,
  handlers: Record<string, (route: Route, url: URL) => Promise<void> | void>,
) {
  const unexpected: string[] = []
  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const url = new URL(route.request().url())
    const path = url.pathname
    if (path === '/api/auth/me') return json(route, 200, USER)
    if (path === `/api/runs/${RUN_ID}/status`) return json(route, 200, STATUS)
    if (path === `/api/runs/${RUN_ID}/findings`) {
      return json(route, 200, { total: 0, items: [] })
    }
    const handler = handlers[path]
    if (handler) return handler(route, url)
    unexpected.push(`${route.request().method()} ${url.pathname}${url.search}`)
    return json(route, 404, {
      error: { code: 'UNEXPECTED_MOCK', message: `Rota mockada ausente: ${path}` },
    })
  })
  return { unexpected }
}

test('visão geral densa usa modo compacto, alterna rótulos/legenda e acompanha o tema', async ({
  page,
}) => {
  const destinations = Array.from({ length: 45 }, (_, index) => ({
    ...node(`table:postgres:public.t${index}`, 'table', `table_${index}`, 'backend.table'),
    qualifiedName: `public.t${index}`,
  }))
  const api = await mockRunApi(page, {
    [`/api/runs/${RUN_ID}`]: (route) => json(route, 200, summary()),
    [`/api/runs/${RUN_ID}/overview`]: (route) =>
      json(route, 200, {
        modules: [
          {
            ...node(MODULE_KEY, 'module', 'dense-module', 'backend.module'),
            qualifiedName: 'com.example:dense-module',
            totals: totals(45),
            byKind: {},
            byLayer: {},
          },
        ],
        totals: totals(45),
        byKind: {},
        byLayer: {},
        destinations,
        destinationsTruncated: false,
        aggregatedEdges: destinations.map((destination, index) => ({
          fromKey: MODULE_KEY,
          toKey: destination.key,
          kind: index % 2 === 0 ? 'writes' : 'reads',
          count: index + 1,
        })),
        aggregatedEdgesTruncated: false,
      }),
  })

  await page.goto(`/runs/${RUN_ID}/architecture`)
  await expect(page.getByRole('heading', { name: 'Visão geral' })).toBeVisible()
  await expect(
    page.getByRole('region', { name: 'Mapa agregado de módulos e destinos' }),
  ).toBeVisible()
  const toolbarSummary = page.locator('.graph-toolbar__summary')
  await expect(toolbarSummary).toContainText('46 nós · 45 relações · modo compacto')

  const legend = page.getByRole('region', { name: 'Legenda do grafo' })
  await expect(legend).toBeVisible()
  await expect(legend).toContainText('Dados (lê, escreve, mapeia)')
  await expect(legend).toContainText('Não resolvido')

  await page.getByRole('button', { name: 'Mostrar rótulos das relações' }).click()
  await expect(
    page.getByRole('button', { name: 'Ocultar rótulos das relações' }),
  ).toBeVisible()
  await expect(toolbarSummary).not.toContainText('modo compacto')

  await page.getByRole('button', { name: 'Ocultar legenda' }).click()
  await expect(legend).toHaveCount(0)
  await page.getByRole('button', { name: 'Mostrar legenda' }).click()
  await expect(legend).toBeVisible()

  await page.getByLabel('Tema').selectOption('dark')
  await expect(page.locator('.graph-surface')).toHaveAttribute('data-theme', 'dark')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await page.getByLabel('Tema').selectOption('light')
  await expect(page.locator('.graph-surface')).toHaveAttribute('data-theme', 'light')
  expect(api.unexpected).toEqual([])
})

test('mapa do módulo e fluxo mantêm deep links, legenda e lista textual', async ({ page }) => {
  const typeKey = 'type:java:com.example.shop.service.OrderService'
  const functionKey = 'function:java:com.example.shop.service.OrderService#place(Order)'
  const flowKey = 'flow:backend:f8c'
  const step = {
    stepKey: 's0',
    parentStepKey: null,
    nodeKey: functionKey,
    viaEdgeKey: null,
    depth: 0,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: node(functionKey, 'function', 'place', 'backend.service'),
    viaEdge: null,
  }
  const flowSummary = {
    key: flowKey,
    entryNodeKey: functionKey,
    scope: 'backend',
    builderVersion: '2',
    truncated: false,
    stepCount: 1,
    entryNode: step.node,
  }
  const api = await mockRunApi(page, {
    [`/api/runs/${RUN_ID}`]: (route) => json(route, 200, summary()),
    [`/api/runs/${RUN_ID}/module-map`]: (route) =>
      json(route, 200, {
        module: node(MODULE_KEY, 'module', 'shop', 'backend.module'),
        groups: [
          {
            layer: 'backend.service',
            stereotype: 'service',
            count: 1,
            truncated: false,
            nodes: [node(typeKey, 'type', 'OrderService', 'backend.service')],
          },
        ],
        surrounding: [],
        surroundingTruncated: false,
        expandedFunctions: null,
        edges: [],
        edgesTruncated: false,
      }),
    [`/api/runs/${RUN_ID}/flows`]: (route) =>
      json(route, 200, { total: 1, items: [flowSummary] }),
    [`/api/runs/${RUN_ID}/flows/detail`]: (route) =>
      json(route, 200, { ...flowSummary, steps: [step] }),
  })

  await page.goto(
    `/runs/${RUN_ID}/architecture?view=module&module=${encodeURIComponent(MODULE_KEY)}`,
  )
  await expect(page.getByRole('heading', { name: 'shop', exact: true })).toBeVisible()
  await expect(
    page.getByRole('region', { name: 'Mapa do módulo shop' }),
  ).toBeVisible()
  await expect(page.getByRole('region', { name: 'Legenda do grafo' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Explicar módulo shop com IA' })).toBeVisible()
  await expect(page.locator('.graph-toolbar__summary')).toContainText('1 nó · 0 relações')

  await page.goto(`/runs/${RUN_ID}/flows?flow=${encodeURIComponent(flowKey)}`)
  await expect(page.getByRole('heading', { name: 'place', exact: true })).toBeVisible()
  await expect(page.getByRole('region', { name: 'DAG do fluxo place' })).toBeVisible()
  await expect(page.getByRole('region', { name: 'Legenda do grafo' })).toBeVisible()
  await expect(
    page.getByRole('list', { name: 'Lista textual ordenada do fluxo' }).getByRole('listitem'),
  ).toHaveCount(1)
  await expect(page.getByRole('link', { name: 'Explicar fluxo place com IA' })).toBeVisible()
  expect(api.unexpected).toEqual([])
})
