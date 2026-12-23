import type { Page, Route } from '@playwright/test'

export const RUN_ID = '11112222-3333-4444-5555-666677778888'
export const MODULE_KEY = 'module:maven:com.example:shop'
export const FLOW_KEY = 'flow:backend:d9e57e6da2dbe94ec837faf4'
export const E2E_FLOW_KEY = 'flow:e2e:0123456789abcdef01234567'
export const E2E_ENTRY = 'ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard'
export const E2E_UNRESOLVED = 'unresolved:http:symbol_not_found:0123456789abcdef'
export const FLOW_ENTRY = 'endpoint:http:POST:/api/orders'
export const FLOW_CONTROLLER =
  'function:java:com.example.shop.web.OrderController#create(OrderRequest)'
export const FLOW_SERVICE = 'function:java:com.example.shop.service.OrderService#place(Order)'
export const FLOW_UNRESOLVED = 'unresolved:java:dynamic:0123456789abcdef'
export const FLOW_EXTERNAL = 'external_service:http:https://payments.example.com'
export const FINDING_KEY = 'finding:PERF-004:0123456789abcdef01234567'
export const FINDING_KEY_2 = 'finding:PERF-003:89abcdef0123456789abcdef'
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
  summary: { nodes: 14, edges: 10, flows: 2 },
  coverage: {
    metrics: {
      'model.nodes': 14,
      'model.edges': 10,
      'model.edges.http_calls': 2,
      'model.edges.renders': 1,
      'model.evidence': 19,
      'model.flows': 2,
      'model.flow_steps': 6,
      'model.unresolved_nodes': 1,
      'worker.java.call_sites': 4,
      'worker.java.calls_resolved': 2,
      'worker.java.calls_inferred': 1,
      'worker.java.calls_unresolved': 1,
      'worker.typescript.ui_components': 1,
      'worker.typescript.hooks': 1,
      'worker.typescript.renders': 1,
      'worker.typescript.http_calls': 2,
      'correlation.http_calls_linked': 0,
      'correlation.http_calls_ambiguous': 1,
      'correlation.http_calls_unlinked': 1,
      'model.findings': 2,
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
  builderVersion: '2',
  truncated: true,
  stepCount: STEPS.length,
  entryNode: STEPS[0].node,
}
const FLOW_DETAIL = {
  key: FLOW_KEY,
  entryNodeKey: FLOW_ENTRY,
  scope: 'backend',
  builderVersion: '2',
  truncated: true,
  stepCount: STEPS.length,
  entryNode: STEPS[0].node,
  steps: STEPS,
}
const E2E_STEPS = [
  {
    stepKey: 's0',
    parentStepKey: null,
    nodeKey: E2E_ENTRY,
    viaEdgeKey: null,
    depth: 0,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: {
      key: E2E_ENTRY,
      kind: 'ui_component',
      name: 'OrderCard',
      qualifiedName: 'frontend/src/components/OrderCard.tsx#OrderCard',
      layer: 'frontend.ui',
    },
    viaEdge: null,
  },
  {
    stepKey: 's1',
    parentStepKey: 's0',
    nodeKey: 'endpoint:http:GET:/api/orders/{id}',
    viaEdgeKey: 'edge:http_calls:1',
    depth: 1,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: {
      key: 'endpoint:http:GET:/api/orders/{id}',
      kind: 'endpoint',
      name: 'GET /api/orders/{id}',
      qualifiedName: '/api/orders/{id}',
      layer: 'backend.endpoint',
    },
    viaEdge: {
      key: 'edge:http_calls:1',
      kind: 'http_calls',
      fromKey: E2E_ENTRY,
      toKey: 'endpoint:http:GET:/api/orders/{id}',
      discriminator: 'GET /api/orders/{}',
      derivation: 'inferred',
      attributes: {
        httpMethod: 'GET',
        urlTemplate: '/api/orders/{}',
        urlKind: 'template',
        matchKind: 'ambiguous',
      },
    },
  },
  {
    stepKey: 's2',
    parentStepKey: 's0',
    nodeKey: E2E_UNRESOLVED,
    viaEdgeKey: 'edge:http_calls:2',
    depth: 1,
    branchIndex: 1,
    isPrimary: false,
    cycleTargetStepKey: null,
    node: {
      key: E2E_UNRESOLVED,
      kind: 'unresolved',
      name: 'GET /api/missing',
      qualifiedName: null,
      layer: 'unresolved',
    },
    viaEdge: {
      key: 'edge:http_calls:2',
      kind: 'http_calls',
      fromKey: E2E_ENTRY,
      toKey: E2E_UNRESOLVED,
      discriminator: 'GET /api/missing',
      derivation: 'direct',
      attributes: {
        httpMethod: 'GET',
        urlTemplate: '/api/missing',
        urlKind: 'literal',
        matchKind: 'unlinked',
      },
    },
  },
]
const E2E_SUMMARY = {
  key: E2E_FLOW_KEY,
  entryNodeKey: E2E_ENTRY,
  scope: 'e2e',
  builderVersion: '2',
  truncated: false,
  stepCount: E2E_STEPS.length,
  entryNode: E2E_STEPS[0].node,
}
const E2E_DETAIL = {
  key: E2E_FLOW_KEY,
  entryNodeKey: E2E_ENTRY,
  scope: 'e2e',
  builderVersion: '2',
  truncated: false,
  stepCount: E2E_STEPS.length,
  entryNode: E2E_STEPS[0].node,
  steps: E2E_STEPS,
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

const AI_STATUS = {
  enabled: true,
  providerName: 'provedor-sintetico',
  consentRequired: true,
  dailyRequestsUsed: 2,
  dailyRequestsLimit: 20,
  dailyTokensUsed: 300,
  dailyTokensLimit: 200000,
  globalBudgetExhausted: false,
}

const AI_EXPLANATION = {
  schemaVersion: 'v0',
  kind: 'finding',
  targetKey: FINDING_KEY,
  status: 'answered',
  claims: [
    {
      text: 'O achado aponta uma coleção sem paginação demonstrável.',
      citations: [{ evidenceId: 'ev-1', quote: 'return repository.save(order);' }],
    },
  ],
  gaps: ['1 evidência(s) omitida(s)'],
  fallback: null,
  model: { provider: 'provedor-sintetico', modelId: 'modelo-sintetico' },
  promptVersion: 'v1',
  contextManifest: {
    runId: RUN_ID,
    kind: 'finding',
    targetKey: FINDING_KEY,
    contextVersion: '1',
    nodeKeys: [FLOW_ENTRY],
    edgeKeys: [],
    flowKeys: [FLOW_KEY],
    findingKeys: [FINDING_KEY],
    evidenceIds: ['ev-1'],
    estimatedTokens: 220,
    tokenBudget: 8000,
    truncated: false,
    redactions: 1,
    omittedEvidence: 1,
  },
}

const AI_ANSWER = {
  ...AI_EXPLANATION,
  kind: 'question',
  targetKey: null,
  promptVersion: 'v2',
  claims: [
    {
      text: 'A operação persiste o pedido no repositório.',
      citations: [{ evidenceId: 'ev-1', quote: 'return repository.save(order);' }],
    },
  ],
  gaps: [],
  contextManifest: {
    ...AI_EXPLANATION.contextManifest,
    kind: 'question',
    targetKey: null,
  },
}

const FINDINGS = [
  {
    key: FINDING_KEY,
    ruleId: 'PERF-004',
    ruleVersion: '1',
    category: 'risk_pattern',
    confidence: 'high',
    title: 'Endpoint de coleção sem paginação ou limite',
    summary:
      'O endpoint POST /api/orders retorna uma coleção e lê orders sem paginação ou limite demonstrável no fluxo analisado.',
    anchors: {
      nodeKeys: [FLOW_ENTRY, FLOW_SERVICE],
      edgeKeys: ['edge:calls:2'],
      flowKeys: [FLOW_KEY],
    },
    evidenceIds: ['ev-1'],
    assumptions: ['O endpoint expõe uma coleção sem parâmetro de paginação/limite.'],
    verification: ['Meça volume, tempo e tamanho da resposta com um volume representativo.'],
    recommendation: {
      action: 'Adicionar paginação com limite máximo e ordenação estável.',
      expectedBenefit: 'Controlar volume lido, serializado e transferido por requisição.',
      risks: ['Mudança de contrato impacta clientes existentes.'],
    },
    refutation: ['Se a tabela tiver tamanho comprovadamente limitado.'],
    inputs: { endpointKey: FLOW_ENTRY, reads: [{ edgeKey: 'edge:reads:1' }] },
  },
  {
    key: FINDING_KEY_2,
    ruleId: 'PERF-003',
    ruleVersion: '1',
    category: 'opportunity',
    confidence: 'medium',
    title: 'Chamadas independentes em sequência',
    summary:
      'A função place executa duas chamadas independentes em sequência para serviços distintos.',
    anchors: {
      nodeKeys: [FLOW_SERVICE],
      edgeKeys: ['edge:calls:2'],
      flowKeys: [FLOW_KEY],
    },
    evidenceIds: ['ev-1'],
    assumptions: ['As chamadas são independentes e idempotentes.'],
    verification: ['Meça a latência total e compare paralelo/combinação sob carga.'],
    recommendation: {
      action: 'Combinar as chamadas em uma única operação ou executá-las em paralelo.',
      expectedBenefit: 'Reduzir a latência acumulada da sequência.',
      risks: ['Paralelismo aumenta a concorrência sobre serviços externos.'],
    },
    refutation: ['Se as chamadas dependerem de ordem ou estado externo.'],
    inputs: { callerKey: FLOW_SERVICE },
  },
]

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
  requests: string[]
}

export async function mockApi(
  page: Page,
  options: { authenticated?: boolean } = {},
): Promise<ApiMock> {
  let authenticated = options.authenticated ?? false
  const unexpected: string[] = []
  const requests: string[] = []

  await page.route(/^https?:\/\/[^/]+\/api\//, async (route) => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    const path = url.pathname
    requests.push(`${method} ${path}${url.search}`)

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
      return json(route, 200, { total: 2, items: [FLOW_SUMMARY, E2E_SUMMARY] })
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/findings`) {
      return json(route, 200, { total: FINDINGS.length, items: FINDINGS })
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/ai/status`) {
      return json(route, 200, AI_STATUS)
    }
    if (method === 'POST' && path === `/api/runs/${RUN_ID}/explanations`) {
      const body = JSON.parse(request.postData() ?? '{}') as {
        kind?: string
        targetKey?: string
      }
      return json(route, 200, {
        ...AI_EXPLANATION,
        kind: body.kind ?? AI_EXPLANATION.kind,
        targetKey: body.targetKey ?? AI_EXPLANATION.targetKey,
        contextManifest: {
          ...AI_EXPLANATION.contextManifest,
          kind: body.kind ?? AI_EXPLANATION.kind,
          targetKey: body.targetKey ?? AI_EXPLANATION.targetKey,
        },
      })
    }
    if (method === 'POST' && path === `/api/runs/${RUN_ID}/questions`) {
      return json(route, 200, AI_ANSWER)
    }
    if (method === 'GET' && path === `/api/runs/${RUN_ID}/flows/detail`) {
      const key = url.searchParams.get('key')
      if (key === FLOW_KEY) return json(route, 200, FLOW_DETAIL)
      if (key === E2E_FLOW_KEY) return json(route, 200, E2E_DETAIL)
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

  return { unexpected, requests }
}
