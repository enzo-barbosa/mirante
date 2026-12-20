import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { extractFacts } from '../src/extractor.js'
import { assertMatchesFactsSchema } from './schema.js'

const fixtureRoot = path.resolve('fixtures/app-snapshot')
const goldenPath = path.resolve('fixtures/golden/app-facts.json')

test('fixture positivo gera fatos determinísticos iguais ao golden', () => {
  const first = extractFacts(fixtureRoot)
  const second = extractFacts(fixtureRoot)
  const serialized = `${JSON.stringify(first, null, 2)}\n`
  assert.equal(`${JSON.stringify(second, null, 2)}\n`, serialized)
  assert.equal(fs.readFileSync(goldenPath, 'utf8'), serialized)
  assertMatchesFactsSchema(first)

  assert.equal(first.factsVersion, 'v0')
  assert.equal(first.workerId, 'ts-analyzer')
  assert.equal(first.workerVersion, '0.1.0')
  assert.equal(first.language, 'typescript')
  assert.equal(first.nodes.length, 9)
  assert.equal(first.edges.length, 3)
  assert.equal(first.httpCalls.length, 5)
  assert.equal(first.diagnostics.length, 1)
  assert.equal(first.diagnostics[0]?.code, 'HTTP_CALL_DYNAMIC_URL')
  assert.deepEqual(first.coverage.metrics, {
    files_discovered: 8,
    files_parsed: 8,
    ui_components: 3,
    functions: 5,
    hooks: 1,
    renders: 3,
    http_calls: 5,
    http_calls_literal: 3,
    http_calls_template: 1,
    http_calls_dynamic: 1,
    routes: 1,
  })

  const nodesByKey = new Map(first.nodes.map((node) => [node.key, node]))
  const ordersPage = nodesByKey.get('ui_component:ts:frontend/src/pages/OrdersPage.tsx#OrdersPage')
  assert.equal(ordersPage?.kind, 'ui_component')
  assert.equal(ordersPage?.metadata.route, '/orders')
  assert.equal(ordersPage?.moduleKey, 'module:frontend:shop-web')
  assert.equal(ordersPage?.qualifiedName, 'frontend/src/pages/OrdersPage.tsx#OrdersPage')
  const formatLabel = nodesByKey.get('function:ts:frontend/src/lib/format.ts#FormatLabel')
  assert.equal(formatLabel?.kind, 'function')
  assert.equal(formatLabel?.metadata.kind, 'function')
  const hook = nodesByKey.get('function:ts:frontend/src/hooks/useOrders.ts#useOrders')
  assert.equal(hook?.metadata.kind, 'hook')
  assert.equal(nodesByKey.has('ui_component:ts:frontend/src/components/Button.test.tsx#IgnoredTestComponent'), false)
  assert.equal(nodesByKey.has('function:ts:frontend/src/lib/api.ts#api'), false)

  const moduleNode = nodesByKey.get('module:frontend:shop-web')
  assert.equal(moduleNode?.metadata.derivationSource, 'frontend_package')
  assert.equal(moduleNode?.metadata.path, 'frontend')
  assert.equal(moduleNode?.evidence[0]?.path, 'frontend/package.json')
  assert.equal(moduleNode?.evidence[0]?.sourceType, 'manifest')

  assert.deepEqual(
    first.httpCalls.map((call) => [call.callerKey, call.httpMethod, call.url, call.urlKind]),
    [
      ['function:ts:frontend/src/hooks/useOrders.ts#useOrders', 'POST', '/api/orders', 'literal'],
      ['function:ts:frontend/src/lib/http.ts#fetchDynamic', 'GET', '<dynamic>', 'dynamic'],
      ['function:ts:frontend/src/lib/http.ts#fetchHealth', 'GET', '/api/health', 'literal'],
      ['function:ts:frontend/src/lib/http.ts#postForm', 'POST', '/api/forms', 'literal'],
      [
        'ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard',
        'GET',
        '/api/orders/{}',
        'template',
      ],
    ],
  )
  const renderEdges = first.edges.map((edge) => [edge.fromKey, edge.toKey])
  assert.ok(
    renderEdges.some(
      ([from, to]) =>
        from === 'ui_component:ts:frontend/src/pages/OrdersPage.tsx#OrdersPage' &&
        to === 'ui_component:ts:frontend/src/components/Button.tsx#Button',
    ),
  )
  assert.ok(
    renderEdges.some(
      ([from, to]) =>
        from === 'ui_component:ts:frontend/src/pages/OrdersPage.tsx#OrdersPage' &&
        to === 'ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard',
    ),
  )
  assert.equal(first.edges.every((edge) => edge.derivation === 'resolved'), true)
  assert.equal(first.edges.every((edge) => edge.evidence.length > 0), true)
  assert.equal(first.nodes.every((node) => node.evidence.length > 0), true)
})
