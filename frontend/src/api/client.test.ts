import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, readCookie } from './client'

function response(status: number, body?: unknown): Response {
  const text = body === undefined ? '' : JSON.stringify(body)
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => text,
  } as Response
}

function mockFetch(responder: () => Response) {
  return vi.fn(async (...args: Parameters<typeof fetch>) => {
    void args
    return responder()
  })
}

describe('api client', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/'
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('faz GET same-origin com Accept JSON e lê o corpo', async () => {
    const fetchMock = mockFetch(() =>
      response(200, { id: 'u1', email: 'a@example.com', displayName: 'Alice' }),
    )
    vi.stubGlobal('fetch', fetchMock)

    const user = await api.me()

    expect(user.email).toBe('a@example.com')
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/auth/me',
      expect.objectContaining({
        method: 'GET',
        credentials: 'same-origin',
        headers: { Accept: 'application/json' },
      }),
    )
  })

  it('envia X-XSRF-TOKEN em mutações e JSON no corpo', async () => {
    document.cookie = 'XSRF-TOKEN=token%2Babc; path=/'
    expect(readCookie('XSRF-TOKEN')).toBe('token+abc')
    const fetchMock = mockFetch(() =>
      response(201, { id: 'p1', name: 'Projeto', createdAt: 'x' }),
    )
    vi.stubGlobal('fetch', fetchMock)

    await api.createProject('Projeto')

    const init = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.headers).toMatchObject({
      Accept: 'application/json',
      'Content-Type': 'application/json',
      'X-XSRF-TOKEN': 'token+abc',
    })
    expect(init.body).toBe(JSON.stringify({ name: 'Projeto' }))
  })

  it('envia multipart sem Content-Type manual e com CSRF', async () => {
    document.cookie = 'XSRF-TOKEN=csrf; path=/'
    const fetchMock = mockFetch(() =>
      response(202, { snapshotId: 's1', runId: 'r1', status: 'queued' }),
    )
    vi.stubGlobal('fetch', fetchMock)
    const file = new File(['zip'], 'sample.zip', { type: 'application/zip' })

    await api.uploadZip('p1', file)

    const init = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    expect((init.body as FormData).get('file')).toBe(file)
    expect(init.headers).toMatchObject({ 'X-XSRF-TOKEN': 'csrf' })
    expect(init.headers).not.toHaveProperty('Content-Type')
  })

  it('converte envelope de erro em ApiError estável', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        response(409, {
          error: { code: 'ACTIVE_RUN_LIMIT_REACHED', message: 'Limite atingido' },
        }),
      ),
    )

    await expect(api.submitGithub('p1', 'https://github.com/o/r')).rejects.toMatchObject({
      name: 'ApiError',
      status: 409,
      code: 'ACTIVE_RUN_LIMIT_REACHED',
      message: 'Limite atingido',
    })
  })

  it('consulta visões, nós, evidências e busca com query codificada e sinal', async () => {
    const fetchMock = mockFetch(() => response(200, {}))
    vi.stubGlobal('fetch', fetchMock)
    const controller = new AbortController()

    await api.runSummary('r 1', controller.signal)
    await api.overview('r 1')
    await api.moduleMap('r 1', 'module:maven:x', {
      expand: 'type:java:Foo#f(a/b)',
      limit: 50,
    })
    await api.node('r 1', 'function:java:Foo#m()')
    await api.neighbors('r 1', 'type:java:Foo', {
      direction: 'out',
      kind: 'calls',
      limit: 10,
    })
    await api.search('r 1', 'place', { limit: 5 })
    await api.snippet('r 1', 'ev-1', { contextLines: 2, maxLines: 10 })
    await api.flows('r 1')
    await api.flowDetail('r 1', 'flow:backend:abc')
    await api.findings('r 1')

    const urls = fetchMock.mock.calls.map(([input]) => input)
    expect(urls).toEqual([
      '/api/runs/r%201',
      '/api/runs/r%201/overview',
      '/api/runs/r%201/module-map?key=module%3Amaven%3Ax&expand=type%3Ajava%3AFoo%23f%28a%2Fb%29&limit=50',
      '/api/runs/r%201/node?key=function%3Ajava%3AFoo%23m%28%29',
      '/api/runs/r%201/neighbors?key=type%3Ajava%3AFoo&direction=out&kind=calls&limit=10',
      '/api/runs/r%201/search?q=place&limit=5',
      '/api/runs/r%201/evidence/ev-1/snippet?contextLines=2&maxLines=10',
      '/api/runs/r%201/flows',
      '/api/runs/r%201/flows/detail?key=flow%3Abackend%3Aabc',
      '/api/runs/r%201/findings',
    ])
    const firstInit = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(firstInit.signal).toBe(controller.signal)
  })

  it('consulta status de IA e envia explicação/pergunta com consentimento e CSRF', async () => {
    document.cookie = 'XSRF-TOKEN=csrf-ai; path=/'
    const fetchMock = mockFetch(() => response(200, { ok: true }))
    vi.stubGlobal('fetch', fetchMock)

    await api.aiStatus('r 1')
    await api.explain('r 1', 'module', 'module:maven:x')
    await api.ask('r 1', 'O que faz o pedido?')

    const urls = fetchMock.mock.calls.map(([input]) => input)
    expect(urls).toEqual([
      '/api/runs/r%201/ai/status',
      '/api/runs/r%201/explanations',
      '/api/runs/r%201/questions',
    ])
    const explainInit = fetchMock.mock.calls[1]?.[1] as RequestInit
    expect(explainInit).toMatchObject({
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
        'X-XSRF-TOKEN': 'csrf-ai',
      },
      body: JSON.stringify({ kind: 'module', targetKey: 'module:maven:x', consent: true }),
    })
    const askInit = fetchMock.mock.calls[2]?.[1] as RequestInit
    expect(askInit).toMatchObject({
      method: 'POST',
      body: JSON.stringify({ question: 'O que faz o pedido?', consent: true }),
    })
  })

  it('propaga abort em vez de converter em erro de rede', async () => {
    const controller = new AbortController()
    controller.abort()
    const abortError = Object.assign(new Error('aborted'), { name: 'AbortError' })
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(abortError)))

    await expect(api.runSummary('r1', controller.signal)).rejects.toBe(abortError)
  })

  it('trata 204, 401 e falha de rede', async () => {
    const unauthorized = vi.fn()
    window.addEventListener('mirante:unauthorized', unauthorized)
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValueOnce(response(204))
        .mockResolvedValueOnce(response(401, { error: { code: 'UNAUTHENTICATED', message: 'Sessão' } }))
        .mockRejectedValueOnce(new TypeError('network')),
    )

    await expect(api.logout()).resolves.toBeUndefined()
    await expect(api.me()).rejects.toBeInstanceOf(ApiError)
    expect(unauthorized).toHaveBeenCalledTimes(1)
    await expect(api.listProjects()).rejects.toMatchObject({ code: 'NETWORK_ERROR', status: 0 })
    window.removeEventListener('mirante:unauthorized', unauthorized)
  })
})
