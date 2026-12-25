import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import App from './App'

const RUN_ID = '11112222-3333-4444-5555-666677778888'
const MODULE_KEY = 'module:maven:com.example:shop'
const SERVICE_TYPE = 'type:java:com.example.shop.service.OrderService'
const IMPL_TYPE = 'type:java:com.example.shop.service.OrderServiceImpl'
const PLACE_SERVICE = 'function:java:com.example.shop.service.OrderService#place(Order)'
const PLACE_IMPL = 'function:java:com.example.shop.service.OrderServiceImpl#place(Order)'
const CONTROLLER_CREATE =
  'function:java:com.example.shop.web.OrderController#create(OrderRequest)'
const TABLE_KEY = 'table:postgres:public.orders'
const FLOW_KEY = 'flow:backend:d9e57e6da2dbe94ec837faf4'
const FLOW_ENTRY = 'endpoint:http:POST:/api/orders'
const FLOW_CONTROLLER =
  'function:java:com.example.shop.web.OrderController#create(OrderRequest)'
const FLOW_SERVICE = 'function:java:com.example.shop.service.OrderService#place(Order)'
const FLOW_UNRESOLVED = 'unresolved:java:dynamic:0123456789abcdef'
const FLOW_EXTERNAL = 'external_service:http:https://payments.example.com'

const USER = { id: 'u1', email: 'alice@example.com', displayName: 'Alice' }
const LIMITS = {
  projects: 0,
  maxProjects: 5,
  activeRuns: 0,
  maxActiveRunsPerUser: 1,
  queuedRuns: 0,
  maxQueueSize: 10,
  storageUsedBytes: 0,
  maxStorageBytesPerUser: 262144000,
}

type Handler = {
  method: string
  path: string | RegExp
  respond: (url: string, init?: RequestInit) => Response
}

function apiResponse(status: number, body?: unknown): Response {
  const text = body === undefined ? '' : JSON.stringify(body)
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => text,
  } as Response
}

function installFetch(handlers: Handler[]) {
  const calls: Array<{ url: string; method: string; init?: RequestInit }> = []
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString()
    const method = (init?.method ?? 'GET').toUpperCase()
    const handler = handlers.find(
      (candidate) =>
        candidate.method === method &&
        (typeof candidate.path === 'string'
          ? candidate.path === url
          : candidate.path.test(url)),
    )
    if (!handler) {
      if (method === 'GET' && /\/api\/runs\/[^/]+\/findings$/.test(url)) {
        calls.push({ url, method, init })
        return apiResponse(200, { total: 0, items: [] })
      }
      throw new Error(`unexpected ${method} ${url}`)
    }
    calls.push({ url, method, init })
    return handler.respond(url, init)
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

function renderAt(path: string) {
  window.history.replaceState(null, '', path)
  return render(<App />)
}

function status(overrides: Record<string, unknown> = {}) {
  return {
    runId: '11112222-3333-4444-5555-666677778888',
    status: 'succeeded',
    stage: 'published',
    progress: 100,
    error: null,
    createdAt: '2026-12-20T12:00:00Z',
    startedAt: '2026-12-20T12:00:01Z',
    finishedAt: '2026-12-20T12:00:02Z',
    updatedAt: '2026-12-20T12:00:02Z',
    ...overrides,
  }
}

function totals(overrides: Record<string, unknown> = {}) {
  return {
    nodes: 0,
    types: 0,
    functions: 0,
    endpoints: 0,
    tables: 0,
    externalServices: 0,
    unresolved: 0,
    ...overrides,
  }
}

function nodeSummary(overrides: Record<string, unknown> = {}) {
  return {
    key: 'type:java:com.example.Node',
    kind: 'type',
    name: 'Node',
    qualifiedName: 'com.example.Node',
    layer: 'backend.service',
    ...overrides,
  }
}

function edgeView(overrides: Record<string, unknown> = {}) {
  return {
    key: 'edge:calls:1',
    kind: 'calls',
    fromKey: PLACE_SERVICE,
    toKey: PLACE_IMPL,
    discriminator: null,
    derivation: 'resolved',
    confidence: null,
    heuristicId: null,
    heuristicVersion: null,
    attributes: { mode: 'sync' },
    evidenceIds: ['ev-1'],
    ...overrides,
  }
}

function nodeDetail(overrides: Record<string, unknown> = {}) {
  return {
    key: PLACE_SERVICE,
    kind: 'function',
    name: 'place',
    qualifiedName: 'com.example.shop.service.OrderService#place(Order)',
    language: 'java',
    moduleKey: MODULE_KEY,
    parentKey: SERVICE_TYPE,
    layer: 'backend.service',
    derivation: 'direct',
    confidence: null,
    metadata: { signature: 'place(Order)' },
    evidence: [],
    ...overrides,
  }
}

function moduleMapBody(overrides: Record<string, unknown> = {}) {
  return {
    module: nodeSummary({
      key: MODULE_KEY,
      kind: 'module',
      name: 'shop',
      qualifiedName: 'com.example:shop',
      layer: 'backend.module',
    }),
    groups: [],
    surrounding: [],
    surroundingTruncated: false,
    expandedFunctions: null,
    edges: [],
    edgesTruncated: false,
    ...overrides,
  }
}

function flowStep(overrides: Record<string, unknown> = {}) {
  return {
    stepKey: 's0',
    parentStepKey: null,
    nodeKey: FLOW_ENTRY,
    viaEdgeKey: null,
    depth: 0,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: nodeSummary({
      key: FLOW_ENTRY,
      kind: 'endpoint',
      name: 'POST /api/orders',
      qualifiedName: 'POST /api/orders',
      layer: 'backend.endpoint',
    }),
    viaEdge: null,
    ...overrides,
  }
}

function flowDetailBody(overrides: Record<string, unknown> = {}) {
  const steps = [
    flowStep(),
    flowStep({
      stepKey: 's1',
      parentStepKey: 's0',
      nodeKey: FLOW_CONTROLLER,
      viaEdgeKey: 'edge:handled_by:1',
      depth: 1,
      node: nodeSummary({
        key: FLOW_CONTROLLER,
        kind: 'function',
        name: 'create',
        qualifiedName: 'com.example.shop.web.OrderController#create(OrderRequest)',
        layer: 'backend.controller',
      }),
      viaEdge: {
        key: 'edge:handled_by:1',
        kind: 'handled_by',
        fromKey: FLOW_ENTRY,
        toKey: FLOW_CONTROLLER,
        discriminator: null,
        derivation: 'direct',
        attributes: {},
      },
    }),
    flowStep({
      stepKey: 's2',
      parentStepKey: 's1',
      nodeKey: FLOW_SERVICE,
      viaEdgeKey: 'edge:calls:2',
      depth: 2,
      node: nodeSummary({
        key: FLOW_SERVICE,
        kind: 'function',
        name: 'place',
        qualifiedName: 'com.example.shop.service.OrderService#place(Order)',
        layer: 'backend.service',
      }),
      viaEdge: {
        key: 'edge:calls:2',
        kind: 'calls',
        fromKey: FLOW_CONTROLLER,
        toKey: FLOW_SERVICE,
        discriminator: null,
        derivation: 'resolved',
        attributes: { mode: 'async', dispatch: 'interface' },
      },
    }),
    flowStep({
      stepKey: 's3',
      parentStepKey: 's2',
      nodeKey: FLOW_UNRESOLVED,
      viaEdgeKey: 'edge:calls:3',
      depth: 3,
      branchIndex: 1,
      isPrimary: false,
      node: nodeSummary({
        key: FLOW_UNRESOLVED,
        kind: 'unresolved',
        name: 'pricing',
        qualifiedName: 'unresolved:pricing',
        layer: 'unresolved',
      }),
      viaEdge: {
        key: 'edge:calls:3',
        kind: 'calls',
        fromKey: FLOW_SERVICE,
        toKey: FLOW_UNRESOLVED,
        discriminator: null,
        derivation: 'inferred',
        attributes: { mode: 'sync' },
      },
    }),
    flowStep({
      stepKey: 's4',
      parentStepKey: 's2',
      nodeKey: FLOW_SERVICE,
      viaEdgeKey: 'edge:calls:4',
      depth: 3,
      branchIndex: 2,
      isPrimary: false,
      cycleTargetStepKey: 's2',
      node: nodeSummary({
        key: FLOW_SERVICE,
        kind: 'function',
        name: 'place',
        qualifiedName: 'com.example.shop.service.OrderService#place(Order)',
        layer: 'backend.service',
      }),
      viaEdge: {
        key: 'edge:calls:4',
        kind: 'calls',
        fromKey: FLOW_SERVICE,
        toKey: FLOW_SERVICE,
        discriminator: null,
        derivation: 'resolved',
        attributes: {},
      },
    }),
    flowStep({
      stepKey: 's5',
      parentStepKey: 's2',
      nodeKey: FLOW_EXTERNAL,
      viaEdgeKey: 'edge:calls_external:5',
      depth: 3,
      branchIndex: 3,
      isPrimary: false,
      node: nodeSummary({
        key: FLOW_EXTERNAL,
        kind: 'external_service',
        name: 'payments.example.com',
        qualifiedName: 'https://payments.example.com',
        layer: 'external',
      }),
      viaEdge: {
        key: 'edge:calls_external:5',
        kind: 'calls_external',
        fromKey: FLOW_SERVICE,
        toKey: FLOW_EXTERNAL,
        discriminator: 'restclient|POST|https://payments.example.com/v1/charge',
        derivation: 'inferred',
        attributes: { protocol: 'https', mode: 'sync' },
      },
    }),
  ]
  return {
    key: FLOW_KEY,
    entryNodeKey: FLOW_ENTRY,
    scope: 'backend',
    builderVersion: '1',
    truncated: true,
    stepCount: steps.length,
    entryNode: steps[0].node,
    steps,
    ...overrides,
  }
}

function flowSummary() {
  return {
    key: FLOW_KEY,
    entryNodeKey: FLOW_ENTRY,
    scope: 'backend',
    builderVersion: '1',
    truncated: true,
    stepCount: 6,
    entryNode: flowStep().node,
  }
}

function flowNodeDetail(key: string) {
  const names: Record<string, string> = {
    [FLOW_ENTRY]: 'POST /api/orders',
    [FLOW_CONTROLLER]: 'create',
    [FLOW_SERVICE]: 'place',
    [FLOW_UNRESOLVED]: 'pricing',
    [FLOW_EXTERNAL]: 'payments.example.com',
  }
  return nodeDetail({
    key,
    kind:
      key === FLOW_ENTRY
        ? 'endpoint'
        : key === FLOW_EXTERNAL
          ? 'external_service'
          : key === FLOW_UNRESOLVED
            ? 'unresolved'
            : 'function',
    name: names[key] ?? 'place',
    evidence: [
      {
        id: 'ev-1',
        path: 'src/main/java/com/example/shop/service/OrderService.java',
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
  })
}

function findingBody(overrides: Record<string, unknown> = {}) {
  return {
    key: 'finding:PERF-004:aaaaaaaaaaaaaaaaaaaaaaaa',
    ruleId: 'PERF-004',
    ruleVersion: '1',
    category: 'risk_pattern',
    confidence: 'high',
    title: 'Endpoint de coleção sem paginação ou limite',
    summary: 'O endpoint GET /api/orders lê orders sem limite demonstrável.',
    anchors: {
      nodeKeys: [FLOW_ENTRY, FLOW_SERVICE],
      edgeKeys: ['edge:calls:2'],
      flowKeys: [FLOW_KEY],
    },
    evidenceIds: ['ev-1'],
    assumptions: ['O endpoint expõe coleção sem paginação.'],
    verification: ['Medir volume e tempo da resposta.'],
    recommendation: {
      action: 'Adicionar paginação com limite máximo.',
      expectedBenefit: 'Controlar volume lido e transferido.',
      risks: ['Mudança de contrato impacta clientes.'],
    },
    refutation: ['Se a tabela tiver tamanho limitado.'],
    inputs: { endpointKey: FLOW_ENTRY, reads: [{ edgeKey: 'edge:reads:1' }] },
    ...overrides,
  }
}

function snippetBody() {
  return {
    evidenceId: 'ev-1',
    path: 'src/main/java/com/example/shop/service/OrderService.java',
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
}

describe('App', () => {
  beforeEach(() => {
    window.history.replaceState(null, '', '/')
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/'
  })

  afterEach(() => {
    cleanup()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
    window.history.replaceState(null, '', '/')
  })

  it('mostra login quando anônimo e autentica pelo login local até o dashboard', async () => {
    let meCalls = 0
    const project = { id: 'p1', name: 'Editalux', createdAt: '2026-12-20T12:00:00Z' }
    installFetch([
      {
        method: 'GET',
        path: '/api/auth/me',
        respond: () => {
          meCalls += 1
          return meCalls === 1
            ? apiResponse(401, {
                error: { code: 'UNAUTHENTICATED', message: 'Autenticação obrigatória' },
              })
            : apiResponse(200, USER)
        },
      },
      {
        method: 'POST',
        path: '/api/auth/local-login',
        respond: () => apiResponse(200, USER),
      },
      {
        method: 'GET',
        path: '/api/projects',
        respond: () => apiResponse(200, { items: [project] }),
      },
      {
        method: 'GET',
        path: '/api/account/limits',
        respond: () =>
          apiResponse(200, {
            ...LIMITS,
            projects: 1,
            activeRuns: 1,
          }),
      },
    ])

    renderAt('/')

    expect(await screen.findByRole('heading', { name: 'Mirante' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Entrar com Google' })).toHaveAttribute(
      'href',
      '/oauth2/authorization/google',
    )
    fireEvent.change(screen.getByLabelText('E-mail'), {
      target: { value: 'alice@example.com' },
    })
    fireEvent.change(screen.getByLabelText('Nome de exibição (opcional)'), {
      target: { value: 'Alice' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Entrar no modo local' }))

    expect(await screen.findByRole('heading', { name: 'Projetos' })).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: 'Editalux' })).toHaveAttribute(
      'href',
      '/projects/p1',
    )
    expect(screen.getByText('Análises ativas').closest('div')).toHaveTextContent('1 / 1')
    expect(window.location.pathname).toBe('/')
  })

  it('redireciona deep link anônimo para /login', async () => {
    installFetch([
      {
        method: 'GET',
        path: '/api/auth/me',
        respond: () =>
          apiResponse(401, {
            error: { code: 'UNAUTHENTICATED', message: 'Autenticação obrigatória' },
          }),
      },
    ])

    renderAt('/projects/p1')

    expect(await screen.findByRole('heading', { name: 'Mirante' })).toBeInTheDocument()
    await waitFor(() => expect(window.location.pathname).toBe('/login'))
  })

  it('dashboard cria e exclui projeto e exibe erro estável de limite', async () => {
    let projects: Array<{ id: string; name: string; createdAt: string }> = []
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: '/api/projects',
        respond: () => apiResponse(200, { items: projects }),
      },
      {
        method: 'GET',
        path: '/api/account/limits',
        respond: () =>
          apiResponse(200, { ...LIMITS, projects: projects.length }),
      },
      {
        method: 'POST',
        path: '/api/projects',
        respond: (_url, init) => {
          if (projects.length >= 5) {
            return apiResponse(409, {
              error: {
                code: 'PROJECT_LIMIT_REACHED',
                message: 'Limite de projetos atingido',
              },
            })
          }
          const body = JSON.parse(String(init?.body)) as { name: string }
          const project = { id: 'newp', name: body.name, createdAt: '2026-12-20T12:00:00Z' }
          projects = [project]
          return apiResponse(201, project)
        },
      },
      {
        method: 'DELETE',
        path: '/api/projects/newp',
        respond: () => {
          projects = []
          return apiResponse(204)
        },
      },
    ])

    renderAt('/')
    expect(await screen.findByRole('heading', { name: 'Projetos' })).toBeInTheDocument()
    expect(await screen.findByText(/Nenhum projeto ainda/)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Nome do projeto'), { target: { value: 'Novo' } })
    fireEvent.click(screen.getByRole('button', { name: 'Criar projeto' }))
    expect(await screen.findByRole('link', { name: 'Novo' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Excluir' }))
    const dialog = await screen.findByRole('dialog', { name: 'Excluir projeto' })
    expect(dialog).toHaveTextContent('Novo')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancelar' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByRole('link', { name: 'Novo' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Excluir' }))
    fireEvent.click(
      within(await screen.findByRole('dialog', { name: 'Excluir projeto' })).getByRole(
        'button',
        { name: 'Confirmar exclusão' },
      ),
    )
    expect(await screen.findByText(/Nenhum projeto ainda/)).toBeInTheDocument()
  })

  it('dashboard mostra erro de API no formulário de criação', async () => {
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: '/api/projects',
        respond: () => apiResponse(200, { items: [] }),
      },
      {
        method: 'GET',
        path: '/api/account/limits',
        respond: () => apiResponse(200, LIMITS),
      },
      {
        method: 'POST',
        path: '/api/projects',
        respond: () =>
          apiResponse(409, {
            error: { code: 'PROJECT_LIMIT_REACHED', message: 'Limite de projetos atingido' },
          }),
      },
    ])

    renderAt('/')
    await screen.findByRole('heading', { name: 'Projetos' })
    fireEvent.change(screen.getByLabelText('Nome do projeto'), { target: { value: 'X' } })
    fireEvent.click(screen.getByRole('button', { name: 'Criar projeto' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Limite de projetos atingido')
    expect(alert).toHaveTextContent('PROJECT_LIMIT_REACHED')
  })

  it('projeto lista runs, mostra erro e envia GitHub navegando ao run', async () => {
    const runId = '11112222-3333-4444-5555-666677778888'
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: '/api/projects/p1',
        respond: () =>
          apiResponse(200, {
            id: 'p1',
            name: 'Projeto Demo',
            createdAt: '2026-12-20T12:00:00Z',
            runs: [
              {
                runId: 'old-run',
                snapshotId: 's1',
                sourceType: 'zip',
                sourceRef: 'demo.zip',
                snapshotStatus: 'failed',
                status: 'failed',
                stage: 'failed',
                progress: 10,
                error: { code: 'ZIP_INVALID', message: 'ZIP inválido' },
                createdAt: '2026-12-20T12:00:00Z',
                startedAt: null,
                finishedAt: '2026-12-20T12:00:01Z',
                updatedAt: '2026-12-20T12:00:01Z',
              },
            ],
          }),
      },
      {
        method: 'POST',
        path: '/api/projects/p1/snapshots/github',
        respond: () =>
          apiResponse(202, {
            snapshotId: 's2',
            runId,
            status: 'queued',
          }),
      },
      {
        method: 'GET',
        path: `/api/runs/${runId}/status`,
        respond: () => apiResponse(200, status({ runId })),
      },
    ])

    renderAt('/projects/p1')

    expect(await screen.findByRole('heading', { name: 'Projeto Demo' })).toBeInTheDocument()
    expect(screen.getByText('demo.zip')).toBeInTheDocument()
    expect(screen.getByText(/ZIP inválido/)).toBeInTheDocument()
    expect(screen.getByText(/ZIP_INVALID/)).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('URL do repositório'), {
      target: { value: 'https://github.com/octo/demo' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Analisar GitHub' }))

    expect(await screen.findByRole('heading', { name: 'Análise 11112222' })).toBeInTheDocument()
    expect(screen.getByText('Concluída', { selector: '.badge' })).toBeInTheDocument()
    expect(window.location.pathname).toBe(`/runs/${runId}/architecture`)
    fireEvent.click(screen.getByRole('link', { name: 'Achados' }))
    expect(await screen.findByText(/Nenhum achado determinístico publicado nesta análise/)).toBeInTheDocument()
    expect(window.location.pathname).toBe(`/runs/${runId}/findings`)
  })

  it('projeto envia ZIP via multipart e navega ao run', async () => {
    const runId = '99998888-3333-4444-5555-666677778888'
    const calls = installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: '/api/projects/p2',
        respond: () =>
          apiResponse(200, {
            id: 'p2',
            name: 'Projeto ZIP',
            createdAt: '2026-12-20T12:00:00Z',
            runs: [],
          }),
      },
      {
        method: 'POST',
        path: '/api/projects/p2/snapshots/zip',
        respond: () => apiResponse(202, { snapshotId: 's3', runId, status: 'queued' }),
      },
      {
        method: 'GET',
        path: `/api/runs/${runId}/status`,
        respond: () => apiResponse(200, status({ runId })),
      },
    ])

    renderAt('/projects/p2')
    await screen.findByRole('heading', { name: 'Projeto ZIP' })
    const file = new File(['zip'], 'sample.zip', { type: 'application/zip' })
    const input = screen.getByLabelText(/Arquivo ZIP/)
    fireEvent.change(input, { target: { files: [file] } })
    const form = screen.getByRole('button', { name: 'Enviar ZIP' }).closest('form')
    expect(form).not.toBeNull()
    fireEvent.submit(form!)

    expect(await screen.findByRole('heading', { name: 'Análise 99998888' })).toBeInTheDocument()
    expect(window.location.pathname).toBe(`/runs/${runId}/architecture`)
    expect(
      calls.some(
        (call) =>
          call.url === '/api/projects/p2/snapshots/zip' &&
          call.method === 'POST' &&
          call.init?.body instanceof FormData,
      ),
    ).toBe(true)
  })

  it('run failed mostra erro/estágio, deep link de seção e aba de achados', async () => {
    const runId = '77776666-3333-4444-5555-666677778888'
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${runId}/status`,
        respond: () =>
          apiResponse(
            200,
            status({
              runId,
              status: 'failed',
              stage: 'failed',
              progress: 30,
              error: { code: 'ZIP_INVALID', message: 'ZIP inválido ou ausente' },
            }),
          ),
      },
    ])

    renderAt(`/runs/${runId}/flows`)

    expect(await screen.findByRole('heading', { name: 'Análise 77776666' })).toBeInTheDocument()
    expect(screen.getByText('Falhou', { selector: '.badge' })).toBeInTheDocument()
    expect(screen.getByText(/ZIP inválido ou ausente/)).toBeInTheDocument()
    expect(screen.getByText(/ZIP_INVALID/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Fluxos' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(
      screen.getByText('Os fluxos ficarão disponíveis quando a análise concluir.'),
    ).toBeInTheDocument()
    fireEvent.click(screen.getByRole('link', { name: 'Achados' }))
    expect(
      await screen.findByText('Os achados ficarão disponíveis quando a análise concluir.'),
    ).toBeInTheDocument()
    expect(window.location.pathname).toBe(`/runs/${runId}/findings`)
  })

  it('run ativo cancela pela API e atualiza o status', async () => {
    const runId = 'cccccccc-3333-4444-5555-666677778888'
    const calls = installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${runId}/status`,
        respond: () =>
          apiResponse(
            200,
            status({
              runId,
              status: 'queued',
              stage: 'queued',
              progress: 0,
              startedAt: null,
              finishedAt: null,
            }),
          ),
      },
      {
        method: 'POST',
        path: `/api/runs/${runId}/cancel`,
        respond: () =>
          apiResponse(
            200,
            status({
              runId,
              status: 'cancelled',
              stage: 'cancelled',
              progress: 0,
              finishedAt: '2026-12-20T12:00:03Z',
            }),
          ),
      },
    ])

    renderAt(`/runs/${runId}/architecture`)
    expect(await screen.findByRole('heading', { name: 'Análise cccccccc' })).toBeInTheDocument()
    expect(screen.getByText('Na fila', { selector: '.badge' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Cancelar análise' }))

    expect(await screen.findByText('Cancelada', { selector: '.badge' })).toBeInTheDocument()
    expect(
      calls.some(
        (call) => call.url === `/api/runs/${runId}/cancel` && call.method === 'POST',
      ),
    ).toBe(true)
  })

  it('rota desconhecida mostra 404 autenticado e logout volta ao login', async () => {
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: '/api/projects',
        respond: () => apiResponse(200, { items: [] }),
      },
      {
        method: 'GET',
        path: '/api/account/limits',
        respond: () => apiResponse(200, LIMITS),
      },
      { method: 'POST', path: '/api/auth/logout', respond: () => apiResponse(204) },
    ])

    renderAt('/pagina-inexistente')
    expect(
      await screen.findByRole('heading', { name: 'Página não encontrada' }),
    ).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Ir para projetos' }))
    expect(await screen.findByRole('heading', { name: 'Projetos' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Sair' }))
    expect(await screen.findByRole('heading', { name: 'Mirante' })).toBeInTheDocument()
    await waitFor(() => expect(window.location.pathname).toBe('/login'))
    expect(window.location.search).toBe('')
  })

  it('visão geral carrega cobertura, módulos e destinos e abre o mapa do módulo', async () => {
    const moduleMapUrl = `/api/runs/${RUN_ID}/module-map?key=${encodeURIComponent(MODULE_KEY)}`
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}`,
        respond: () =>
          apiResponse(200, {
            runId: RUN_ID,
            status: 'succeeded',
            stage: 'published',
            progress: 100,
            versions: { modelVersion: 'v0' },
            summary: { nodes: 14 },
            coverage: {
              metrics: {
                'model.nodes': 14,
                'model.edges': 10,
                'model.flows': 1,
                'model.flow_steps': 8,
                'model.evidence': 19,
                'worker.java.call_sites': 4,
                'extra.metric': 7,
              },
            },
          }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/overview`,
        respond: () =>
          apiResponse(
            200,
            moduleMapBody({
              modules: [
                {
                  key: MODULE_KEY,
                  name: 'shop',
                  qualifiedName: 'com.example:shop',
                  totals: totals({
                    nodes: 13,
                    types: 5,
                    functions: 4,
                    endpoints: 1,
                    tables: 1,
                    externalServices: 1,
                    unresolved: 1,
                  }),
                  byKind: { type: 5 },
                  byLayer: { 'backend.service': 4 },
                },
              ],
              totals: totals({ nodes: 14 }),
              byKind: { module: 1 },
              byLayer: { 'backend.module': 1 },
              destinations: [
                nodeSummary({
                  key: TABLE_KEY,
                  kind: 'table',
                  name: 'orders',
                  qualifiedName: 'public.orders',
                  layer: 'backend.table',
                }),
              ],
              destinationsTruncated: false,
              aggregatedEdges: [
                { fromKey: MODULE_KEY, toKey: TABLE_KEY, kind: 'writes', count: 2 },
              ],
              aggregatedEdgesTruncated: false,
            }),
          ),
      },
      {
        method: 'GET',
        path: moduleMapUrl,
        respond: () => apiResponse(200, moduleMapBody()),
      },
    ])

    renderAt(`/runs/${RUN_ID}/architecture`)

    expect(await screen.findByRole('heading', { name: 'Visão geral' })).toBeInTheDocument()
    expect(await screen.findByText('Cobertura da análise')).toBeInTheDocument()
    expect(screen.getByText('Chamadas (Java)').closest('div')).toHaveTextContent('4')
    expect(screen.getByText(/Outras métricas de cobertura \(1\)/)).toBeInTheDocument()
    expect(
      await screen.findByRole('region', { name: 'Mapa agregado de módulos e destinos' }),
    ).toBeInTheDocument()
    expect(screen.getByText('Relações agregadas (1)')).toBeInTheDocument()
    expect(screen.getByText(/escreve \(writes\) ×2/)).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Abrir módulo shop' }))

    expect(await screen.findByRole('heading', { name: 'shop' })).toBeInTheDocument()
    expect(await screen.findByText('Grupos por camada e estereótipo')).toBeInTheDocument()
    const params = new URLSearchParams(window.location.search)
    expect(params.get('view')).toBe('module')
    expect(params.get('module')).toBe(MODULE_KEY)
  })

  it('visão geral destaca cobertura de frontend, vínculo HTTP e renderizações', async () => {
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}`,
        respond: () =>
          apiResponse(200, {
            runId: RUN_ID,
            status: 'succeeded',
            stage: 'published',
            progress: 100,
            versions: { modelVersion: 'v0' },
            summary: { nodes: 23, edges: 17, flows: 5 },
            coverage: {
              metrics: {
                'model.nodes': 23,
                'model.edges': 17,
                'model.edges.http_calls': 6,
                'model.edges.renders': 1,
                'model.flows': 5,
                'model.flow_steps': 20,
                'model.evidence': 32,
                'model.unresolved_nodes': 3,
                'worker.typescript.ui_components': 2,
                'worker.typescript.hooks': 1,
                'worker.typescript.renders': 1,
                'worker.typescript.http_calls': 5,
                'correlation.http_calls_linked': 2,
                'correlation.http_calls_ambiguous': 1,
                'correlation.http_calls_unlinked': 2,
                'model.findings': 0,
              },
            },
          }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/overview`,
        respond: () =>
          apiResponse(
            200,
            moduleMapBody({
              modules: [],
              totals: totals(),
              byKind: {},
              byLayer: {},
              destinations: [],
              destinationsTruncated: false,
              aggregatedEdges: [],
              aggregatedEdgesTruncated: false,
            }),
          ),
      },
    ])

    renderAt(`/runs/${RUN_ID}/architecture`)

    expect(await screen.findByText('Cobertura da análise')).toBeInTheDocument()
    const expectations: Array<[string, string]> = [
      ['Chamadas HTTP', '6'],
      ['Relações de renderização', '1'],
      ['Componentes de UI', '2'],
      ['Hooks', '1'],
      ['Renderizações (TS)', '1'],
      ['Chamadas HTTP (TS)', '5'],
      ['Chamadas HTTP vinculadas', '2'],
      ['Chamadas HTTP ambíguas', '1'],
      ['Chamadas HTTP não vinculadas', '2'],
    ]
    for (const [label, value] of expectations) {
      expect(screen.getByText(label).closest('div')).toHaveTextContent(value)
    }
    expect(screen.queryByText(/Outras métricas de cobertura/)).not.toBeInTheDocument()
  })

  it('fluxos exibe fluxo e2e ponta a ponta com ramo ambíguo e folha unresolved', async () => {
    const flowKey = 'flow:e2e:0123456789abcdef01234567'
    const entryKey = 'ui_component:ts:frontend/src/components/OrderCard.tsx#OrderCard'
    const unresolvedKey = 'unresolved:http:symbol_not_found:0123456789abcdef'
    const detailUrl = `/api/runs/${RUN_ID}/flows/detail?key=${encodeURIComponent(flowKey)}`
    const entryNode = nodeSummary({
      key: entryKey,
      kind: 'ui_component',
      name: 'OrderCard',
      qualifiedName: 'frontend/src/components/OrderCard.tsx#OrderCard',
      layer: 'frontend.ui',
    })
    const endpointKey = 'endpoint:http:GET:/api/orders/{id}'
    const ambiguousEndpoint = nodeSummary({
      key: endpointKey,
      kind: 'endpoint',
      name: 'GET /api/orders/{id}',
      qualifiedName: '/api/orders/{id}',
      layer: 'backend.endpoint',
    })
    const unresolvedNode = nodeSummary({
      key: unresolvedKey,
      kind: 'unresolved',
      name: 'GET /api/missing',
      qualifiedName: null,
      layer: 'unresolved',
    })
    const steps = [
      {
        stepKey: 's0',
        parentStepKey: null,
        nodeKey: entryKey,
        viaEdgeKey: null,
        depth: 0,
        branchIndex: 0,
        isPrimary: true,
        cycleTargetStepKey: null,
        node: entryNode,
        viaEdge: null,
      },
      {
        stepKey: 's1',
        parentStepKey: 's0',
        nodeKey: endpointKey,
        viaEdgeKey: 'edge:http_calls:1',
        depth: 1,
        branchIndex: 0,
        isPrimary: true,
        cycleTargetStepKey: null,
        node: ambiguousEndpoint,
        viaEdge: {
          key: 'edge:http_calls:1',
          kind: 'http_calls',
          fromKey: entryKey,
          toKey: endpointKey,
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
        nodeKey: unresolvedKey,
        viaEdgeKey: 'edge:http_calls:2',
        depth: 1,
        branchIndex: 1,
        isPrimary: false,
        cycleTargetStepKey: null,
        node: unresolvedNode,
        viaEdge: {
          key: 'edge:http_calls:2',
          kind: 'http_calls',
          fromKey: entryKey,
          toKey: unresolvedKey,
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
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () =>
          apiResponse(200, {
            total: 1,
            items: [
              {
                key: flowKey,
                entryNodeKey: entryKey,
                scope: 'e2e',
                builderVersion: '2',
                truncated: false,
                stepCount: 3,
                entryNode,
              },
            ],
          }),
      },
      {
        method: 'GET',
        path: detailUrl,
        respond: () =>
          apiResponse(200, {
            key: flowKey,
            entryNodeKey: entryKey,
            scope: 'e2e',
            builderVersion: '2',
            truncated: false,
            stepCount: 3,
            entryNode,
            steps,
          }),
      },
    ])

    renderAt(`/runs/${RUN_ID}/flows`)

    expect(await screen.findByRole('heading', { name: 'Fluxos de operação' })).toBeInTheDocument()
    const flowLink = await screen.findByRole('link', {
      name: `Abrir fluxo OrderCard (${flowKey})`,
    })
    expect(flowLink).toHaveTextContent('Ponta a ponta')
    fireEvent.click(flowLink)

    expect(await screen.findByRole('heading', { name: 'OrderCard' })).toBeInTheDocument()
    expect(screen.getByText('Fluxo Ponta a ponta')).toBeInTheDocument()
    expect(
      await screen.findByRole('region', { name: 'DAG do fluxo OrderCard' }),
    ).toBeInTheDocument()
    const stepList = screen.getByRole('list', { name: 'Lista textual ordenada do fluxo' })
    expect(within(stepList).getAllByRole('listitem')).toHaveLength(3)
    expect(within(stepList).getByText(/Via http_calls · inferida/)).toBeInTheDocument()
    expect(within(stepList).getByText(/Via http_calls · direta/)).toBeInTheDocument()
    expect(within(stepList).getByText(/ramificação 1/)).toBeInTheDocument()
    expect(within(stepList).getByText(/GET \/api\/missing/)).toBeInTheDocument()
    expect(new URLSearchParams(window.location.search).get('flow')).toBe(flowKey)
  })

  it('mapa do módulo agrupa, expande funções e abre nó e evidência em texto puro', async () => {
    const baseUrl = `/api/runs/${RUN_ID}/module-map?key=${encodeURIComponent(MODULE_KEY)}`
    const expandUrl = `${baseUrl}&expand=${encodeURIComponent(IMPL_TYPE)}`
    const nodeUrl = `/api/runs/${RUN_ID}/node?key=${encodeURIComponent(IMPL_TYPE)}`
    const snippetUrl = `/api/runs/${RUN_ID}/evidence/ev-1/snippet`
    const controllerNode = nodeSummary({
      key: 'type:java:com.example.shop.web.OrderController',
      name: 'OrderController',
      qualifiedName: 'com.example.shop.web.OrderController',
      layer: 'backend.controller',
    })
    const serviceNode = nodeSummary({
      key: SERVICE_TYPE,
      name: 'OrderService',
      qualifiedName: 'com.example.shop.service.OrderService',
      layer: 'backend.service',
    })
    const implNode = nodeSummary({
      key: IMPL_TYPE,
      name: 'OrderServiceImpl',
      qualifiedName: 'com.example.shop.service.OrderServiceImpl',
      layer: 'backend.service',
    })
    const tableNode = nodeSummary({
      key: TABLE_KEY,
      kind: 'table',
      name: 'orders',
      qualifiedName: 'public.orders',
      layer: 'backend.table',
    })
    const baseMap = moduleMapBody({
      groups: [
        {
          layer: 'backend.controller',
          stereotype: 'controller',
          count: 1,
          truncated: false,
          nodes: [controllerNode],
        },
        {
          layer: 'backend.service',
          stereotype: 'service',
          count: 2,
          truncated: false,
          nodes: [serviceNode, implNode],
        },
      ],
      surrounding: [tableNode],
      edges: [
        {
          key: 'edge:implements',
          kind: 'implements',
          fromKey: IMPL_TYPE,
          toKey: SERVICE_TYPE,
          discriminator: null,
          derivation: 'resolved',
        },
      ],
    })
    const expandedMap = moduleMapBody({
      groups: baseMap.groups,
      surrounding: baseMap.surrounding,
      edges: baseMap.edges,
      expandedFunctions: {
        typeKey: IMPL_TYPE,
        total: 1,
        truncated: false,
        items: [
          nodeSummary({
            key: PLACE_IMPL,
            kind: 'function',
            name: 'place',
            qualifiedName: 'com.example.shop.service.OrderServiceImpl#place(Order)',
            layer: 'backend.service',
          }),
        ],
      },
    })
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      { method: 'GET', path: baseUrl, respond: () => apiResponse(200, baseMap) },
      { method: 'GET', path: expandUrl, respond: () => apiResponse(200, expandedMap) },
      {
        method: 'GET',
        path: nodeUrl,
        respond: () =>
          apiResponse(
            200,
            nodeDetail({
              key: IMPL_TYPE,
              kind: 'type',
              name: 'OrderServiceImpl',
              qualifiedName: 'com.example.shop.service.OrderServiceImpl',
              metadata: { stereotype: 'service', annotations: ['Service'] },
              evidence: [
                {
                  id: 'ev-1',
                  path: 'src/main/java/com/example/shop/service/OrderServiceImpl.java',
                  startLine: 8,
                  startCol: 1,
                  endLine: 15,
                  endCol: 5,
                  sourceType: 'code',
                  producerType: 'adapter',
                  producerId: 'java-analyzer',
                  producerVersion: '0.1.0',
                  note: null,
                },
              ],
            }),
          ),
      },
      {
        method: 'GET',
        path: snippetUrl,
        respond: () =>
          apiResponse(200, {
            evidenceId: 'ev-1',
            path: 'src/main/java/com/example/shop/service/OrderServiceImpl.java',
            startLine: 8,
            startCol: 1,
            endLine: 15,
            endCol: 5,
            contextLines: 3,
            maxLines: 80,
            fromLine: 5,
            toLine: 9,
            truncated: false,
            lines: [
              { line: 5, text: 'linha 5' },
              { line: 8, text: '<script>alert("x")</script>' },
              { line: 9, text: 'linha 9' },
            ],
          }),
      },
    ])

    renderAt(
      `/runs/${RUN_ID}/architecture?view=module&module=${encodeURIComponent(MODULE_KEY)}`,
    )

    expect(await screen.findByRole('heading', { name: 'shop' })).toBeInTheDocument()
    expect(screen.getByText('Grupos por camada e estereótipo')).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: 'Explicar módulo shop com IA' }),
    ).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}/ai?targetKind=module&targetKey=${encodeURIComponent(MODULE_KEY)}`,
    )
    fireEvent.click(
      screen.getByRole('button', {
        name: `Expandir funções de OrderServiceImpl (${IMPL_TYPE})`,
      }),
    )

    expect(await screen.findByRole('heading', { name: 'Funções expandidas (1)' })).toBeInTheDocument()
    expect(new URLSearchParams(window.location.search).get('expand')).toBe(IMPL_TYPE)
    expect(
      screen.getByRole('button', { name: `Selecionar place (${PLACE_IMPL})` }),
    ).toBeInTheDocument()

    fireEvent.click(
      screen.getByRole('button', { name: `Selecionar OrderServiceImpl (${IMPL_TYPE})` }),
    )
    expect(await screen.findByRole('heading', { name: 'OrderServiceImpl' })).toBeInTheDocument()
    expect(screen.getByText(/"stereotype": "service"/)).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: /Ver trecho de/ }))
    const drawer = await screen.findByRole('complementary', { name: 'Gaveta de evidência' })
    const snippet = await within(drawer).findByLabelText(/Trecho de/)
    expect(snippet.querySelector('script')).toBeNull()
    expect(snippet).toHaveTextContent('<script>alert("x")</script>')
    expect(snippet.querySelectorAll('[data-in-span="true"]').length).toBeGreaterThan(0)
    expect(new URLSearchParams(window.location.search).get('evidence')).toBe('ev-1')

    fireEvent.click(within(drawer).getByRole('button', { name: 'Fechar evidência' }))
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('evidence')).toBeNull(),
    )
  })

  it('exploração acumula vizinhança, expande sob demanda e aplica filtros na URL', async () => {
    const neighborsUrl = new RegExp(`^/api/runs/${RUN_ID}/neighbors\\?`)
    const nodeUrl = new RegExp(`^/api/runs/${RUN_ID}/node\\?`)
    const implNeighbor = nodeSummary({
      key: PLACE_IMPL,
      kind: 'function',
      name: 'place',
      qualifiedName: 'com.example.shop.service.OrderServiceImpl#place(Order)',
      layer: 'backend.service',
    })
    const controllerNeighbor = nodeSummary({
      key: CONTROLLER_CREATE,
      kind: 'function',
      name: 'create',
      qualifiedName: 'com.example.shop.web.OrderController#create(OrderRequest)',
      layer: 'backend.controller',
    })
    const tableNeighbor = nodeSummary({
      key: TABLE_KEY,
      kind: 'table',
      name: 'orders',
      qualifiedName: 'public.orders',
      layer: 'backend.table',
    })
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: nodeUrl,
        respond: (url) => {
          const key = new URL(url, 'http://localhost').searchParams.get('key') ?? ''
          return apiResponse(
            200,
            nodeDetail({
              key,
              name: key === PLACE_IMPL ? 'place' : 'place',
              parentKey: key === PLACE_IMPL ? IMPL_TYPE : SERVICE_TYPE,
            }),
          )
        },
      },
      {
        method: 'GET',
        path: neighborsUrl,
        respond: (url) => {
          const params = new URL(url, 'http://localhost').searchParams
          const key = params.get('key') ?? ''
          const direction = params.get('direction') ?? 'both'
          const limit = Number(params.get('limit') ?? 50)
          if (key === PLACE_IMPL) {
            return apiResponse(200, {
              nodeKey: key,
              direction,
              kind: null,
              limit,
              truncated: false,
              items:
                direction === 'out'
                  ? []
                  : [
                      {
                        direction: 'out',
                        neighbor: tableNeighbor,
                        edge: edgeView({
                          key: 'edge:writes:1',
                          kind: 'writes',
                          fromKey: PLACE_IMPL,
                          toKey: TABLE_KEY,
                          derivation: 'inferred',
                          attributes: { mode: 'sync' },
                        }),
                      },
                    ],
            })
          }
          if (direction === 'out') {
            return apiResponse(200, {
              nodeKey: key,
              direction,
              kind: null,
              limit,
              truncated: false,
              items: [
                {
                  direction: 'out',
                  neighbor: implNeighbor,
                  edge: edgeView({
                    key: 'edge:calls:1',
                    derivation: 'inferred',
                    heuristicId: 'interface-dispatch',
                    heuristicVersion: '1',
                    confidence: 'medium',
                    attributes: { mode: 'sync' },
                  }),
                },
              ],
            })
          }
          return apiResponse(200, {
            nodeKey: key,
            direction,
            kind: null,
            limit,
            truncated: limit === 50,
            items: [
              {
                direction: 'out',
                neighbor: implNeighbor,
                edge: edgeView({
                  derivation: 'inferred',
                  heuristicId: 'interface-dispatch',
                  heuristicVersion: '1',
                  confidence: 'medium',
                }),
              },
              {
                direction: 'in',
                neighbor: controllerNeighbor,
                edge: edgeView({
                  key: 'edge:calls:2',
                  fromKey: CONTROLLER_CREATE,
                  toKey: PLACE_SERVICE,
                  attributes: { mode: 'sync' },
                }),
              },
            ],
          })
        },
      },
    ])

    renderAt(
      `/runs/${RUN_ID}/architecture?view=explore&node=${encodeURIComponent(PLACE_SERVICE)}`,
    )

    expect(await screen.findByRole('heading', { name: 'Explorando: place' })).toBeInTheDocument()
    expect(await screen.findByText(/truncada em 50 itens/)).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Nós no grafo (3)' })).toBeInTheDocument()
    expect(
      screen.getByRole('region', { name: 'Mapa de exploração da vizinhança' }),
    ).toBeInTheDocument()

    fireEvent.click(
      screen.getByRole('button', {
        name: `Expandir vizinhança de place (${PLACE_IMPL})`,
      }),
    )
    expect(await screen.findByRole('heading', { name: 'Nós no grafo (4)' })).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: `Selecionar orders (${TABLE_KEY})` }),
    ).toBeInTheDocument()

    fireEvent.click(
      screen.getByRole('button', {
        name: `Selecionar place (${PLACE_IMPL})`,
      }),
    )
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('node')).toBe(PLACE_IMPL),
    )
    expect(screen.getByRole('heading', { name: 'Nós no grafo (4)' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Aumentar limite' }))
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('limit')).toBe('100'),
    )
    expect(await screen.findByRole('heading', { name: 'Nós no grafo (2)' })).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText('Direção'), { target: { value: 'out' } })
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('direction')).toBe('out'),
    )
    expect(await screen.findByRole('heading', { name: 'Nós no grafo (1)' })).toBeInTheDocument()
    const params = new URLSearchParams(window.location.search)
    expect(params.get('view')).toBe('explore')
    expect(params.get('limit')).toBe('100')
  })

  it('busca global abre com Ctrl+K, fecha com Esc e navega ao nó no contexto', async () => {
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () => apiResponse(200, { total: 0, items: [] }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/search?q=place&limit=10`,
        respond: () =>
          apiResponse(200, {
            q: 'place',
            limit: 10,
            truncated: true,
            items: [
              nodeSummary({
                key: PLACE_SERVICE,
                kind: 'function',
                name: 'place',
                qualifiedName: 'com.example.shop.service.OrderService#place(Order)',
              }),
            ],
          }),
      },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/node\?/,
        respond: () => apiResponse(200, nodeDetail()),
      },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/neighbors\?/,
        respond: () =>
          apiResponse(200, {
            nodeKey: PLACE_SERVICE,
            direction: 'both',
            kind: null,
            limit: 50,
            truncated: false,
            items: [],
          }),
      },
    ])

    renderAt(`/runs/${RUN_ID}/flows`)
    expect(await screen.findByRole('heading', { name: 'Fluxos de operação' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Buscar no modelo/ })).toBeInTheDocument()

    fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
    const dialog = await screen.findByRole('dialog', { name: 'Busca global no modelo' })
    expect(dialog).toBeInTheDocument()
    fireEvent.keyDown(window, { key: 'Escape' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    fireEvent.click(screen.getByRole('button', { name: /Buscar no modelo/ }))
    const reopened = await screen.findByRole('dialog', { name: 'Busca global no modelo' })
    fireEvent.change(within(reopened).getByLabelText('Termo de busca'), {
      target: { value: 'place' },
    })
    fireEvent.click(within(reopened).getByRole('button', { name: 'Buscar' }))

    const result = await within(reopened).findByRole('button', { name: /place/ })
    expect(within(reopened).getByText(/Busca truncada em 10 resultados/)).toBeInTheDocument()
    fireEvent.click(result)

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(
      await screen.findByRole('heading', { name: 'Explorando: place' }),
    ).toBeInTheDocument()
    const url = new URL(window.location.href)
    expect(url.pathname).toBe(`/runs/${RUN_ID}/architecture`)
    expect(url.searchParams.get('view')).toBe('explore')
    expect(url.searchParams.get('node')).toBe(PLACE_SERVICE)
  })

  it('mapa do módulo exibe erro estável com código e permite tentar novamente', async () => {
    let calls = 0
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/module-map\?/,
        respond: () => {
          calls += 1
          if (calls === 1) {
            return apiResponse(404, {
              error: { code: 'MODULE_NOT_FOUND', message: 'Módulo não encontrado' },
            })
          }
          return apiResponse(200, moduleMapBody())
        },
      },
    ])

    renderAt(
      `/runs/${RUN_ID}/architecture?view=module&module=${encodeURIComponent('module:maven:missing')}`,
    )

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Módulo não encontrado')
    expect(alert).toHaveTextContent('MODULE_NOT_FOUND')
    fireEvent.click(within(alert).getByRole('button', { name: 'Tentar novamente' }))
    expect(await screen.findByRole('heading', { name: 'shop' })).toBeInTheDocument()
    expect(calls).toBe(2)
  })

  it('fluxos lista, abre o DAG/lista ordenada e seleciona passo com painel e evidência', async () => {
    const detailUrl = `/api/runs/${RUN_ID}/flows/detail?key=${encodeURIComponent(FLOW_KEY)}`
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () => apiResponse(200, { total: 1, items: [flowSummary()] }),
      },
      { method: 'GET', path: detailUrl, respond: () => apiResponse(200, flowDetailBody()) },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/node\?/,
        respond: (url) => {
          const key = new URL(url, 'http://localhost').searchParams.get('key') ?? ''
          return apiResponse(200, flowNodeDetail(key))
        },
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/evidence/ev-1/snippet`,
        respond: () => apiResponse(200, snippetBody()),
      },
    ])

    renderAt(`/runs/${RUN_ID}/flows`)

    expect(await screen.findByRole('heading', { name: 'Fluxos de operação' })).toBeInTheDocument()
    expect(document.title).toBe('Fluxos — Análise — Mirante')
    const flowLink = await screen.findByRole('link', {
      name: `Abrir fluxo POST /api/orders (${FLOW_KEY})`,
    })
    expect(screen.getByText(/Selecione um fluxo na lista/)).toBeInTheDocument()
    fireEvent.click(flowLink)

    expect(await screen.findByRole('heading', { name: 'POST /api/orders' })).toBeInTheDocument()
    expect(new URLSearchParams(window.location.search).get('flow')).toBe(FLOW_KEY)
    expect(
      screen.getByRole('link', { name: 'Explicar fluxo POST /api/orders com IA' }),
    ).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}/ai?targetKind=flow&targetKey=${encodeURIComponent(FLOW_KEY)}`,
    )
    expect(
      await screen.findByRole('region', { name: 'DAG do fluxo POST /api/orders' }),
    ).toBeInTheDocument()
    expect(screen.getByText(/Fluxo truncado pelo orçamento do builder/)).toBeInTheDocument()

    const stepList = screen.getByRole('list', { name: 'Lista textual ordenada do fluxo' })
    expect(within(stepList).getAllByRole('listitem')).toHaveLength(6)
    expect(within(stepList).getByText(/Via calls · resolvida · async/)).toBeInTheDocument()
    expect(within(stepList).getByText(/Via calls · inferida/)).toBeInTheDocument()
    expect(within(stepList).getByText(/ramificação 1/)).toBeInTheDocument()
    expect(within(stepList).getByText(/ciclo → s2/)).toBeInTheDocument()
    expect(within(stepList).getByText(/Via calls_external · inferida/)).toBeInTheDocument()

    const cycleStepButton = within(stepList).getByRole('button', {
      name: 'Passo s4: place (function)',
    })
    fireEvent.click(cycleStepButton)
    expect(cycleStepButton).toHaveAttribute('aria-pressed', 'true')
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('step')).toBe('s4'),
    )

    const panel = await screen.findByRole('complementary', { name: 'Painel do nó' })
    expect(await within(panel).findByRole('heading', { name: 'place' })).toBeInTheDocument()
    fireEvent.click(within(panel).getByRole('button', { name: /Ver trecho de/ }))

    const drawer = await screen.findByRole('complementary', { name: 'Gaveta de evidência' })
    const snippet = await within(drawer).findByLabelText(/Trecho de/)
    expect(snippet).toHaveTextContent('return repository.save(order);')
    expect(new URLSearchParams(window.location.search).get('evidence')).toBe('ev-1')
  })

  it('deep link de fluxo restaura passo e evidência e fecha os painéis pela URL', async () => {
    const detailUrl = `/api/runs/${RUN_ID}/flows/detail?key=${encodeURIComponent(FLOW_KEY)}`
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () => apiResponse(200, { total: 1, items: [flowSummary()] }),
      },
      { method: 'GET', path: detailUrl, respond: () => apiResponse(200, flowDetailBody()) },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/node\?/,
        respond: (url) => {
          const key = new URL(url, 'http://localhost').searchParams.get('key') ?? ''
          return apiResponse(200, flowNodeDetail(key))
        },
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/evidence/ev-1/snippet`,
        respond: () => apiResponse(200, snippetBody()),
      },
    ])

    renderAt(
      `/runs/${RUN_ID}/flows?flow=${encodeURIComponent(FLOW_KEY)}&step=s2&evidence=ev-1`,
    )

    expect(await screen.findByRole('heading', { name: 'POST /api/orders' })).toBeInTheDocument()
    const stepList = await screen.findByRole('list', {
      name: 'Lista textual ordenada do fluxo',
    })
    expect(
      within(stepList).getByRole('button', { name: 'Passo s2: place (function)' }),
    ).toHaveAttribute('aria-pressed', 'true')
    const panel = await screen.findByRole('complementary', { name: 'Painel do nó' })
    const drawer = await screen.findByRole('complementary', { name: 'Gaveta de evidência' })
    expect(await within(panel).findByRole('heading', { name: 'place' })).toBeInTheDocument()
    expect(await within(drawer).findByLabelText(/Trecho de/)).toHaveTextContent(
      'public Order place(Order order) {',
    )

    fireEvent.click(within(drawer).getByRole('button', { name: 'Fechar evidência' }))
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('evidence')).toBeNull(),
    )
    expect(screen.queryByRole('complementary', { name: 'Gaveta de evidência' })).toBeNull()
    expect(screen.getByRole('complementary', { name: 'Painel do nó' })).toBeInTheDocument()

    fireEvent.click(within(panel).getByRole('button', { name: 'Fechar painel' }))
    await waitFor(() =>
      expect(new URLSearchParams(window.location.search).get('step')).toBeNull(),
    )
    expect(screen.queryByRole('complementary', { name: 'Painel do nó' })).toBeNull()
  })

  it('passo desconhecido no deep link de fluxo avisa sem quebrar o DAG', async () => {
    const detailUrl = `/api/runs/${RUN_ID}/flows/detail?key=${encodeURIComponent(FLOW_KEY)}`
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () => apiResponse(200, { total: 1, items: [flowSummary()] }),
      },
      { method: 'GET', path: detailUrl, respond: () => apiResponse(200, flowDetailBody()) },
    ])

    renderAt(`/runs/${RUN_ID}/flows?flow=${encodeURIComponent(FLOW_KEY)}&step=s999`)

    expect(await screen.findByRole('heading', { name: 'POST /api/orders' })).toBeInTheDocument()
    expect(
      await screen.findByText(/Passo “s999” não encontrado neste fluxo/),
    ).toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Lista textual ordenada do fluxo' })).toBeInTheDocument()
    expect(screen.queryByRole('complementary', { name: 'Painel do nó' })).toBeNull()
  })

  it('fluxo ausente exibe erro estável com código e permite tentar novamente', async () => {
    let calls = 0
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/flows`,
        respond: () => apiResponse(200, { total: 1, items: [flowSummary()] }),
      },
      {
        method: 'GET',
        path: /^\/api\/runs\/11112222-3333-4444-5555-666677778888\/flows\/detail\?/,
        respond: () => {
          calls += 1
          if (calls === 1) {
            return apiResponse(404, {
              error: { code: 'FLOW_NOT_FOUND', message: 'Fluxo não encontrado' },
            })
          }
          return apiResponse(200, flowDetailBody())
        },
      },
    ])

    renderAt(`/runs/${RUN_ID}/flows?flow=${encodeURIComponent(FLOW_KEY)}`)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Fluxo não encontrado')
    expect(alert).toHaveTextContent('FLOW_NOT_FOUND')
    fireEvent.click(within(alert).getByRole('button', { name: 'Tentar novamente' }))
    expect(await screen.findByRole('heading', { name: 'POST /api/orders' })).toBeInTheDocument()
    expect(calls).toBe(2)
  })
  it('achados lista, detalha, abre evidência e preserva deep link', async () => {
    const first = findingBody()
    const second = findingBody({
      key: 'finding:PERF-003:bbbbbbbbbbbbbbbbbbbbbbbb',
      ruleId: 'PERF-003',
      category: 'opportunity',
      confidence: 'medium',
      title: 'Chamadas independentes em sequência',
      summary: 'Duas chamadas independentes podem ser combinadas.',
      anchors: { nodeKeys: [PLACE_SERVICE], edgeKeys: [], flowKeys: [] },
      evidenceIds: ['ev-1'],
      assumptions: ['Premissa da segunda.'],
      verification: ['Verificar a segunda.'],
      recommendation: {
        action: 'Combinar chamadas.',
        expectedBenefit: 'Menor latência.',
        risks: ['Concorrência.'],
      },
      refutation: ['Dependência de ordem.'],
      inputs: { callerKey: PLACE_SERVICE },
    })
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/findings`,
        respond: () => apiResponse(200, { total: 2, items: [first, second] }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/evidence/ev-1/snippet`,
        respond: () => apiResponse(200, snippetBody()),
      },
    ])

    renderAt(`/runs/${RUN_ID}/findings`)

    expect(await screen.findByRole('heading', { name: 'Achados' })).toBeInTheDocument()
    expect(await screen.findByText('Achados publicados (2)')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Abrir achado Endpoint de coleção/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Abrir achado Chamadas independentes/ })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('link', { name: /Abrir achado Endpoint de coleção/ }))

    const detail = await screen.findByRole('complementary', { name: 'Detalhe do achado' })
    expect(
      within(detail).getByRole('link', {
        name: 'Explicar achado Endpoint de coleção sem paginação ou limite com IA',
      }),
    ).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}/ai?targetKind=finding&targetKey=${encodeURIComponent(first.key)}`,
    )
    expect(detail).toHaveTextContent('Endpoint de coleção sem paginação ou limite')
    expect(detail).toHaveTextContent('Padrão de risco')
    expect(detail).toHaveTextContent('Confiança Alta')
    expect(detail).toHaveTextContent('O endpoint expõe coleção sem paginação.')
    expect(detail).toHaveTextContent('Medir volume e tempo da resposta.')
    expect(detail).toHaveTextContent('Adicionar paginação com limite máximo.')
    expect(detail).toHaveTextContent('Controlar volume lido e transferido.')
    expect(detail).toHaveTextContent('Mudança de contrato impacta clientes.')
    expect(detail).toHaveTextContent('Se a tabela tiver tamanho limitado.')
    expect(detail).toHaveTextContent('endpointKey')
    const nodeAnchor = within(detail).getByRole('link', { name: `Ver nó ${FLOW_ENTRY}` })
    expect(nodeAnchor).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}/architecture?view=explore&node=${encodeURIComponent(FLOW_ENTRY)}`,
    )
    const flowAnchor = within(detail).getByRole('link', { name: `Ver fluxo ${FLOW_KEY}` })
    expect(flowAnchor).toHaveAttribute(
      'href',
      `/runs/${RUN_ID}/flows?flow=${encodeURIComponent(FLOW_KEY)}`,
    )
    expect(detail).toHaveTextContent('edge:calls:2')

    fireEvent.click(within(detail).getByRole('button', { name: 'Ver trecho da evidência ev-1' }))
    const drawer = await screen.findByRole('complementary', { name: 'Gaveta de evidência' })
    expect(await within(drawer).findByText('return repository.save(order);')).toBeInTheDocument()
    let params = new URLSearchParams(window.location.search)
    expect(params.get('finding')).toBe(first.key)
    expect(params.get('evidence')).toBe('ev-1')

    fireEvent.click(within(drawer).getByRole('button', { name: 'Fechar evidência' }))
    await waitFor(() => expect(screen.queryByRole('complementary', { name: 'Gaveta de evidência' })).toBeNull())
    params = new URLSearchParams(window.location.search)
    expect(params.get('finding')).toBe(first.key)
    expect(params.get('evidence')).toBeNull()
  })

  it('deep link de achado restaura detalhe e evidência; achado desconhecido permite limpar', async () => {
    const finding = findingBody()
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/findings`,
        respond: () => apiResponse(200, { total: 1, items: [finding] }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/evidence/ev-1/snippet`,
        respond: () => apiResponse(200, snippetBody()),
      },
    ])

    renderAt(
      `/runs/${RUN_ID}/findings?finding=${encodeURIComponent(finding.key)}&evidence=ev-1`,
    )

    expect(await screen.findByRole('complementary', { name: 'Detalhe do achado' })).toHaveTextContent(
      'Endpoint de coleção sem paginação ou limite',
    )
    expect(await screen.findByRole('complementary', { name: 'Gaveta de evidência' })).toHaveTextContent(
      'return repository.save(order);',
    )
    expect(new URLSearchParams(window.location.search).get('finding')).toBe(finding.key)

    cleanup()
    renderAt(`/runs/${RUN_ID}/findings?finding=achado-inexistente`)
    expect(
      await screen.findByText(/Achado “achado-inexistente” não encontrado nesta análise/),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Abrir achado Endpoint de coleção/ })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Limpar seleção' }))
    await waitFor(() => expect(window.location.search).toBe(''))
  })

  it('achados renderiza dados do servidor como texto puro e trata erro com retry', async () => {
    const unsafe = findingBody({
      key: 'finding:TEST:seguro',
      ruleId: 'PERF-001',
      title: '<script>alert("x")</script> título',
      summary: '<img src=x onerror=alert(1)> resumo',
      inputs: { note: '<script>input</script>', ok: true },
    })
    let calls = 0
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/findings`,
        respond: () => {
          calls += 1
          if (calls === 1) {
            return apiResponse(500, { error: { code: 'INTERNAL_ERROR', message: 'Falha' } })
          }
          return apiResponse(200, { total: 1, items: [unsafe] })
        },
      },
    ])
    const { container } = renderAt(`/runs/${RUN_ID}/findings?finding=${encodeURIComponent(unsafe.key)}`)
    await waitFor(() => expect(container.querySelector('[role="alert"]')).not.toBeNull())
    fireEvent.click(screen.getByRole('button', { name: 'Tentar novamente' }))
    expect((await screen.findAllByText('<script>alert("x")</script> título')).length).toBeGreaterThan(0)
    fireEvent.click(screen.getByRole('link', { name: /Abrir achado/ }))
    expect(await screen.findByRole('complementary', { name: 'Detalhe do achado' })).toHaveTextContent(
      '<img src=x onerror=alert(1)> resumo',
    )
    expect(container.querySelector('script')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
  })

  it('visão geral exibe badge de achado no nó do grafo sem sobrescrever o badge existente', async () => {
    const finding = findingBody({
      anchors: {
        nodeKeys: [TABLE_KEY],
        edgeKeys: [],
        flowKeys: [],
      },
    })
    installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}`,
        respond: () =>
          apiResponse(200, {
            runId: RUN_ID,
            status: 'succeeded',
            stage: 'published',
            progress: 100,
            versions: { modelVersion: 'v0' },
            summary: { nodes: 14 },
            coverage: { metrics: { 'model.nodes': 14, 'model.findings': 1 } },
          }),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/overview`,
        respond: () =>
          apiResponse(
            200,
            moduleMapBody({
              modules: [],
              totals: totals({ nodes: 14 }),
              byKind: {},
              byLayer: {},
              destinations: [nodeSummary({ key: TABLE_KEY, kind: 'table', name: 'orders', layer: 'backend.table' })],
              destinationsTruncated: false,
              aggregatedEdges: [],
              aggregatedEdgesTruncated: false,
            }),
          ),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/findings`,
        respond: () => apiResponse(200, { total: 1, items: [finding] }),
      },
    ])

    renderAt(`/runs/${RUN_ID}/architecture`)
    await expect(
      screen.findByRole('region', { name: 'Mapa agregado de módulos e destinos' }),
    ).resolves.toBeInTheDocument()
    expect((await screen.findAllByText('1 achado')).length).toBeGreaterThan(0)
    expect(
      within(
        screen.getByRole('region', { name: 'Mapa agregado de módulos e destinos' }),
      ).getByText('Tabela'),
    ).toBeInTheDocument()
  })

  it('rota /ai ativa aba IA, atualiza título e oculta formulários quando IA está desligada', async () => {
    const calls = installFetch([
      { method: 'GET', path: '/api/auth/me', respond: () => apiResponse(200, USER) },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/status`,
        respond: () => apiResponse(200, status({ runId: RUN_ID })),
      },
      {
        method: 'GET',
        path: `/api/runs/${RUN_ID}/ai/status`,
        respond: () =>
          apiResponse(200, {
            enabled: false,
            providerName: 'provedor-configurado',
            consentRequired: true,
            dailyRequestsUsed: 0,
            dailyRequestsLimit: 20,
            dailyTokensUsed: 0,
            dailyTokensLimit: 200000,
            globalBudgetExhausted: false,
          }),
      },
    ])

    renderAt(`/runs/${RUN_ID}/ai`)

    expect(
      await screen.findByRole('heading', { name: 'IA — explicações e perguntas' }),
    ).toBeInTheDocument()
    expect(document.title).toBe('IA — Análise — Mirante')
    const tab = screen.getByRole('link', { name: 'IA' })
    expect(tab).toHaveAttribute('aria-current', 'page')
    expect(await screen.findByText(/IA desligada/)).toBeInTheDocument()
    expect(screen.queryByRole('checkbox')).toBeNull()
    expect(screen.queryByText('Perguntar à IA')).toBeNull()
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  })
})
