import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import App from './App'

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
    if (!handler) throw new Error(`unexpected ${method} ${url}`)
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
    expect(await screen.findByText(/Nenhum achado ainda/)).toBeInTheDocument()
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
    expect(await screen.findByText(/Nenhum achado ainda/)).toBeInTheDocument()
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
  })
})
