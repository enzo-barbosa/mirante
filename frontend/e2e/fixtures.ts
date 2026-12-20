import type { Page, Route } from '@playwright/test'

export const RUN_ID = '11112222-3333-4444-5555-666677778888'
export const MODULE_KEY = 'module:maven:com.example:shop'
export const FLOW_KEY = 'flow:backend:d9e57e6da2dbe94ec837faf4'
export const FLOW_ENTRY = 'endpoint:http:POST:/api/orders'
export const FLOW_CONTROLLER =
  'function:java:com.example.shop.web.OrderController#create(OrderRequest)'
export const FLOW_SERVICE = 'function:java:com.example.shop.service.OrderService#place(Order)'
export const FLOW_UNRESOLVED = 'unresolved:java:dynamic:0123456789abcdef'
export const FLOW_EXTERNAL = 'external_service:http:https://payments.example.com'
const PLACE_SERVICE = 'function:java:com.example.shop.service.OrderService#place(Order)'
const TABLE_KEY = 'table:postgres:public.orders'
const EVIDENCE_PATH = 'src/main/java/com/example/shop/service/OrderService.java'

const USER = { id: 'u1', email: 'alice@example.com', displayName: 'Alice' }
const LIMITS = {
  projects: 1,
  maxProjects: 5,
  activeRuns: 0,
  maxActiveRunsPerUser: 1,
  queuedRuns: 0,
  maxQueueSize: 10,
  storageUsedBytes: 1024,
  maxStorageBytesPerUser: 262144000,
}
const PROJECT = { id: 'p1', name: 'Editalux', createdAt: '2026-12-20T12:00:00Z' }
const TIMESTAMPS = {
  createdAt: '2026-12-20T12:00:00Z',
  startedAt: '2026-12-20T12:00:01Z',
  finishedAt: '2026-12-20T12:00:02Z',
  updatedAt: '2026-12-20T12:00:02Z',
}
const RUN_STATUS = {
  runId: RUN_ID,
  status: 'succeeded',
  stage: 'published',
  progress: 100,
  error: null,
  ...TIMESTAMPS,
}
const PROJECT_DETAIL = {
  ...PROJECT,
  runs: [
    {
      runId: RUN_ID,
      snapshotId: 's1',
      sourceType: 'github',
      sourceRef: 'https://github.com/octo/editalux',
      snapshotStatus: 'ready',
      status: 'succeeded',
      stage: 'published',
      progress: 100,
      error: null,
      ...TIMESTAMPS,
    },
  ],
}
const RUN_SUMMARY = {
  runId: RUN_ID,
  status: 'succeeded',
  stage: 'published',
  progress: 100,
  versions: { modelVersion: 'v0' },
  summary: { nodes: 14, edges: 10, flows: 1 },
  coverage: {
    metrics: {
      'model.nodes': 14,
      'model.edges': 10,
      'model.evidence': 19,
      'model.flows': 1,
      'model.flow_steps': 6,
      'worker.java.call_sites': 4,
      'worker.java.calls_resolved': 2,
      'worker.java.calls_inferred': 1,
      'worker.java.calls_unresolved': 1,
      'model.findings': 0,
    },
  },
}

function summary(key: string, kind: string, name: string, layer: string) {
  return { key, kind, name, qualifiedName: `com.example.${name}`, layer }
}

const STEPS = [
  {
    stepKey: 's0',
    parentStepKey: null,
    nodeKey: FLOW_ENTRY,
    viaEdgeKey: null,
    depth: 0,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: summary(FLOW_ENTRY, 'endpoint', 'POST /api/orders', 'backend.endpoint'),
    viaEdge: null,
  },
  {
    stepKey: 's1',
    parentStepKey: 's0',
    nodeKey: FLOW_CONTROLLER,
    viaEdgeKey: 'edge:handled_by:1',
    depth: 1,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: summary(FLOW_CONTROLLER, 'function', 'create', 'backend.controller'),
    viaEdge: {
      key: 'edge:handled_by:1',
      kind: 'handled_by',
      fromKey: FLOW_ENTRY,
      toKey: FLOW_CONTROLLER,
      discriminator: null,
      derivation: 'direct',
      attributes: {},
    },
  },
  {
    stepKey: 's2',
    parentStepKey: 's1',
    nodeKey: FLOW_SERVICE,
    viaEdgeKey: 'edge:calls:2',
    depth: 2,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: summary(FLOW_SERVICE, 'function', 'place', 'backend.service'),
    viaEdge: {
      key: 'edge:calls:2',
      kind: 'calls',
      fromKey: FLOW_CONTROLLER,
      toKey: FLOW_SERVICE,
      discriminator: null,
      derivation: 'resolved',
      attributes: { mode: 'async', dispatch: 'interface' },
    },
  },
  {
    stepKey: 's3',
    parentStepKey: 's2',
    nodeKey: FLOW_UNRESOLVED,
    viaEdgeKey: 'edge:calls:3',
    depth: 3,
    branchIndex: 1,
    isPrimary: false,
    cycleTargetStepKey: null,
    node: summary(FLOW_UNRESOLVED, 'unresolved', 'pricing', 'unresolved'),
    viaEdge: {
      key: 'edge:calls:3',
      kind: 'calls',
      fromKey: FLOW_SERVICE,
      toKey: FLOW_UNRESOLVED,
      discriminator: null,
      derivation: 'inferred',
      attributes: { mode: 'sync' },
    },
  },
  {
    stepKey: 's4',
    parentStepKey: 's2',
    nodeKey: FLOW_SERVICE,
    viaEdgeKey: 'edge:calls:4',
    depth: 3,
    branchIndex: 2,
    isPrimary: false,
    cycleTargetStepKey: 's2',
    node: summary(FLOW_SERVICE, 'function', 'place', 'backend.service'),
    viaEdge: {
      key: 'edge:calls:4',
      kind: 'calls',
      fromKey: FLOW_SERVICE,
      toKey: FLOW_SERVICE,
      discriminator: null,
      derivation: 'resolved',
      attributes: {},
    },
  },
  {
    stepKey: 's5',
    parentStepKey: 's2',
    nodeKey: FLOW_EXTERNAL,
    viaEdgeKey: 'edge:calls_external:5',
    depth: 3,
    branchIndex: 3,
    isPrimary: false,
    cycleTargetStepKey: null,
    node: summary(FLOW_EXTERNAL, 'external_service', 'payments.example.com', 'external'),
    viaEdge: {
      key: 'edge:calls_external:5',
      kind: 'calls_external',
      fromKey: FLOW_SERVICE,
      toKey: FLOW_EXTERNAL,
      discriminator: 'restclient|POST|https://payments.example.com/v1/charge',
      derivation: 'inferred',
      attributes: { protocol: 'https', mode: 'sync' },
    },
  },
]

const FLOW_SUMMARY = {
  key: FLOW_KEY,
  entryNodeKey: FLOW_ENTRY,
  scope: 'backend',
  builderVersion: '1',
  truncated: true,
  stepCount: STEPS.length,
  entryNode: STEPS[0].node,
}
const FLOW_DETAIL = {
  key: FLOW_KEY,
  entryNodeKey: FLOW_ENTRY,
  scope: 'backend',
  builderVersion: '1',
  truncated: true,
  stepCount: STEPS.length,
  entryNode: STEPS[0].node,
  steps: STEPS,
}
const OVERVIEW = {
  modules: [
    {
      key: MODULE_KEY,
      name: 'shop',
      qualifiedName: 'com.example:shop',
      totals: {
        nodes: 13,
        types: 5,
        functions: 4,
        endpoints: 1,
        tables: 1,
        externalServices: 1,
        unresolved: 1,
      },
      byKind: { type: 5, function: 4 },
      byLayer: { 'backend.service': 4 },
    },
  ],
  totals: {
    nodes: 14,
    types: 5,
    functions: 4,
    endpoints: 1,
    tables: 1,
    externalServices: 1,
    unresolved: 1,
  },
  byKind: { module: 1, type: 5 },
  byLayer: { 'backend.module': 1 },
  destinations: [
    summary(TABLE_KEY, 'table', 'orders', 'backend.table'),
    summary(FLOW_EXTERNAL, 'external_service', 'payments.example.com', 'external'),
  ],
  destinationsTruncated: false,
  aggregatedEdges: [
    { fromKey: MODULE_KEY, toKey: TABLE_KEY, kind: 'writes', count: 2 },
  ],
  aggregatedEdgesTruncated: false,
}

function nodeDetail(key: string) {
  const names: Record<string, string> = {
    [FLOW_ENTRY]: 'POST /api/orders',
    [FLOW_CONTROLLER]: 'create',
    [FLOW_SERVICE]: 'place',
    [FLOW_UNRESOLVED]: 'pricing',
    [FLOW_EXTERNAL]: 'payments.example.com',
  }
  const kinds: Record<string, string> = {
    [FLOW_ENTRY]: 'endpoint',
    [FLOW_EXTERNAL]: 'external_service',
    [FLOW_UNRESOLVED]: 'unresolved',
  }
  return {
    key,
    kind: kinds[key] ?? 'function',
    name: names[key] ?? 'place',
    qualifiedName: `com.example.${names[key] ?? 'place'}`,
    language: 'java',
    moduleKey: MODULE_KEY,
    parentKey: null,
    layer: 'backend.service',
    derivation: 'direct',
    confidence: null,
    metadata: { signature: 'place(Order)' },
    evidence: [
      {
        id: 'ev-1',
        path: EVIDENCE_PATH,
        startLine: 8,
        startCol: 1,
        endLine: 12,
        endCol: 5,
        sourceType: 'code',
        producerType: 'adapter',
        producerId: 'java-analyzer',
        producerVersion: '0.1.0',
        note: null,
      },
    ],
  }
}

const SNIPPET = {
  evidenceId: 'ev-1',
  path: EVIDENCE_PATH,
  startLine: 8,
  startCol: 1,
  endLine: 12,
  endCol: 5,
  contextLines: 3,
  maxLines: 80,
  fromLine: 8,
  toLine: 9,
  truncated: false,
  lines: [
    { line: 8, text: 'public Order place(Order order) {' },
    { line: 9, text: '  return repository.save(order);' },
  ],
}

const SEARCH_RESULT = {
  q: 'place',
  limit: 10,
  truncated: false,
  items: [
    summary(PLACE_SERVICE, 'function', 'place', 'backend.service'),
  ],
}

function json(route: Route, status: number, body?: unknown) {
  return route.fulfill({
    status,
    contentType: 'application/json',
    body: body === undefined ? '' : JSON.stringify(body),
  })
}

export interface ApiMock {
  unexpected: string[]
}

export async function mockApi(
  page: Page,
  options: { authenticated?: boolean } = {},
): Promise<ApiMock> {
  let authenticated = options.authenticated ?? false
  const unexpected: string[] = []

  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    const path = url.pathname

    if (method === 'POST' && path === '/api/auth/local-login') {
      authenticated = true
      return json(route, 200, USER)
    }
    if (method === 'POST' && path === '/api/auth/logout') {
      authenticated = false
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/auth/me') {
      return authenticated
        ? json(route, 200, USER)
        : json(route, 401, {
            error: { code: 'UNAUTHENTICATED', message: 'Autenticação obrigatória' },
          })
    }
    if (!authenticated) {
      return json(route, 401, {
        error: { code: 'UNAUTHENTICATED', message: 'Autenticação obrigatória' },
      })
    }

    if (method === 'GET' && path === '/api/projects') {
      return json(route, 200, { items: [PROJECT] })
    }
    if (method === 'GET' && path === '/api/account/limits') {
      return json(route, 200, LIMITS)
    }
    if (method === 'GET' && path === '/api/projects/p1') {
      return json(route, 200, PROJECT_DETAIL)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/status`) {
      return json(route, 200, RUN_STATUS)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}`) {
      return json(route, 200, RUN_SUMMARY)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/overview`) {
      return json(route, 200, OVERVIEW)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/flows`) {
      return json(route, 200, { total: 1, items: [FLOW_SUMMARY] })
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/flows/detail`) {
      if (url.searchParams.get('key') === FLOW_KEY) return json(route, 200, FLOW_DETAIL)
      return json(route, 404, { error: { code: 'FLOW_NOT_FOUND', message: 'Fluxo não encontrado' } })
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/node`) {
      return json(route, 200, nodeDetail(url.searchParams.get('key') ?? ''))
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/evidence/ev-1/snippet`) {
      return json(route, 200, SNIPPET)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/search`) {
      return json(route, 200, { ...SEARCH_RESULT, q: url.searchParams.get('q') ?? 'place' })
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/neighbors`) {
      return json(route, 200, {
        nodeKey: url.searchParams.get('key') ?? '',
        direction: url.searchParams.get('direction') ?? 'both',
        kind: url.searchParams.get('kind'),
        limit: Number(url.searchParams.get('limit') ?? 50),
        truncated: false,
        items: [],
      })
    }

    unexpected.push(`${method} ${path}${url.search}`)
    return json(route, 404, {
      error: { code: 'UNEXPECTED_MOCK', message: `Rota mockada ausente: ${method} ${path}` },
    })
  })

  return { unexpected }
}
