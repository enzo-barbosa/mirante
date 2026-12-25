import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { RouterProvider } from '../../lib/router'
import type { AiStatus, Explanation } from '../../api/client'
import { AiView } from './AiView'

const RUN_ID = '11112222-3333-4444-5555-666677778888'
const FINDING_KEY = 'finding:PERF-004:0123456789abcdef01234567'

const STATUS: AiStatus = {
  enabled: true,
  providerName: 'provedor-teste',
  consentRequired: true,
  dailyRequestsUsed: 2,
  dailyRequestsLimit: 20,
  dailyTokensUsed: 300,
  dailyTokensLimit: 200000,
  globalBudgetExhausted: false,
}

const MANIFEST = {
  runId: RUN_ID,
  kind: 'finding',
  targetKey: FINDING_KEY,
  contextVersion: '1',
  nodeKeys: ['function:java:Foo#bar()'],
  edgeKeys: [],
  flowKeys: [],
  findingKeys: [FINDING_KEY],
  evidenceIds: ['ev-1'],
  estimatedTokens: 123,
  tokenBudget: 8000,
  truncated: false,
  redactions: 1,
  omittedEvidence: 0,
}

const EXPLANATION: Explanation = {
  schemaVersion: 'v0',
  kind: 'finding',
  targetKey: FINDING_KEY,
  status: 'answered',
  claims: [
    {
      text: 'O achado aponta uma coleção sem paginação.',
      citations: [{ evidenceId: 'ev-1', quote: 'return repository.save(order);' }],
    },
  ],
  gaps: ['1 evidência(s) omitida(s)'],
  fallback: null,
  model: { provider: 'provedor-teste', modelId: 'modelo-teste' },
  promptVersion: 'v1',
  contextManifest: MANIFEST,
}

const QUESTION_ANSWER: Explanation = {
  ...EXPLANATION,
  kind: 'question',
  targetKey: null,
  promptVersion: 'v2',
  claims: [
    {
      text: 'A operação salva o pedido no repositório.',
      citations: [{ evidenceId: 'ev-1', quote: 'return repository.save(order);' }],
    },
  ],
  gaps: [],
  contextManifest: { ...MANIFEST, kind: 'question', targetKey: null },
}

const FALLBACK_ANSWER: Explanation = {
  ...EXPLANATION,
  status: 'insufficient_evidence',
  claims: [],
  fallback: 'não há evidência na análise',
  gaps: ['1 afirmação(ões) sem citação válida descartada(s)'],
}

const SNIPPET = {
  evidenceId: 'ev-1',
  path: 'src/main/java/com/example/shop/service/OrderService.java',
  startLine: 8,
  startCol: 1,
  endLine: 9,
  endCol: 2,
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

function apiResponse(status: number, body?: unknown): Response {
  const text = body === undefined ? '' : JSON.stringify(body)
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => text,
  } as Response
}

interface FetchCalls {
  url: string
  method: string
  body?: string
}

function installFetch(options: {
  status?: AiStatus
  explanation?: Explanation
  questionAnswer?: Explanation
  explanationError?: { status: number; body: unknown }
  questionError?: { status: number; body: unknown }
}) {
  const calls: FetchCalls[] = []
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString()
    const method = (init?.method ?? 'GET').toUpperCase()
    const body = typeof init?.body === 'string' ? init.body : undefined
    calls.push({ url, method, body })
    if (method === 'GET' && url.endsWith('/ai/status')) {
      return apiResponse(200, options.status ?? STATUS)
    }
    if (method === 'POST' && url.endsWith('/explanations')) {
      if (options.explanationError) {
        return apiResponse(options.explanationError.status, options.explanationError.body)
      }
      return apiResponse(200, options.explanation ?? EXPLANATION)
    }
    if (method === 'POST' && url.endsWith('/questions')) {
      if (options.questionError) {
        return apiResponse(options.questionError.status, options.questionError.body)
      }
      return apiResponse(200, options.questionAnswer ?? QUESTION_ANSWER)
    }
    if (method === 'GET' && url.includes('/evidence/ev-1/snippet')) {
      return apiResponse(200, SNIPPET)
    }
    throw new Error(`unexpected ${method} ${url}`)
  })
  vi.stubGlobal('fetch', fetchMock)
  return calls
}

function renderAi(path: string) {
  window.history.replaceState(null, '', path)
  return render(
    <RouterProvider>
      <AiView runId={RUN_ID} />
    </RouterProvider>,
  )
}

describe('AiView', () => {
  afterEach(() => {
    cleanup()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('mostra estado desligado sem formulários quando app.ai.enabled=false', async () => {
    const calls = installFetch({ status: { ...STATUS, enabled: false } })
    renderAi(`/runs/${RUN_ID}/ai`)

    expect(await screen.findByText(/IA desligada/i)).toBeInTheDocument()
    expect(screen.queryByRole('checkbox')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Perguntar à IA' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Gerar explicação' })).toBeNull()
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  })

  it('mostra uso diário em barras acessíveis sem disparar POST', async () => {
    const calls = installFetch({})
    renderAi(`/runs/${RUN_ID}/ai`)

    const requests = await screen.findByRole('progressbar', {
      name: 'Uso diário de requisições de IA',
    })
    expect(requests).toHaveAttribute('aria-valuenow', '10')
    expect(
      screen.getByRole('progressbar', { name: 'Uso diário de tokens de IA' }),
    ).toHaveAttribute('aria-valuenow', '0')
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0)
  })

  it('mostra erro ao consultar status e recupera com retry manual', async () => {
    let statusCalls = 0
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString()
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'GET' && url.endsWith('/ai/status')) {
        statusCalls += 1
        if (statusCalls === 1) {
          return apiResponse(500, {
            error: { code: 'INTERNAL_ERROR', message: 'Falha ao consultar status da IA' },
          })
        }
        return apiResponse(200, STATUS)
      }
      throw new Error(`unexpected ${method} ${url}`)
    })
    vi.stubGlobal('fetch', fetchMock)
    renderAi(`/runs/${RUN_ID}/ai`)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Falha ao consultar status da IA')
    expect(alert).toHaveTextContent('INTERNAL_ERROR')
    expect(screen.queryByRole('checkbox')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'Tentar novamente' }))

    expect(await screen.findByText('IA habilitada')).toBeInTheDocument()
    expect(statusCalls).toBe(2)
    expect(fetchMock.mock.calls.every(([, init]) => (init?.method ?? 'GET') === 'GET')).toBe(
      true,
    )
  })

  it('exige consentimento, gera explicação do alvo e abre a evidência na gaveta', async () => {
    const calls = installFetch({})
    renderAi(
      `/runs/${RUN_ID}/ai?targetKind=finding&targetKey=${encodeURIComponent(FINDING_KEY)}`,
    )

    const generate = await screen.findByRole('button', { name: 'Gerar explicação' })
    expect(generate).toBeDisabled()
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0)

    const consent = screen.getByRole('checkbox', { name: /Autorizo o envio/ })
    fireEvent.click(consent)
    expect(consent).toBeChecked()
    expect(generate).toBeEnabled()
    fireEvent.click(generate)

    expect(
      await screen.findByRole('heading', { name: 'Explicação do Achado' }),
    ).toBeInTheDocument()
    expect(screen.getByRole('note')).toHaveTextContent(/não um fato determinístico/i)
    expect(screen.getByText('O achado aponta uma coleção sem paginação.')).toBeInTheDocument()
    expect(screen.getByText('return repository.save(order);')).toBeInTheDocument()
    expect(screen.getByText('1 evidência(s) omitida(s)')).toBeInTheDocument()
    expect(consent).not.toBeChecked()
    const post = calls.find((call) => call.method === 'POST')
    expect(post?.url).toBe(`/api/runs/${RUN_ID}/explanations`)
    expect(JSON.parse(post?.body ?? '{}')).toEqual({
      kind: 'finding',
      targetKey: FINDING_KEY,
      consent: true,
    })

    fireEvent.click(screen.getByText('Contexto e modelo usados'))
    expect(screen.getByText('123 / 8000')).toBeInTheDocument()
    expect(screen.getByText('Versão do contexto').nextElementSibling).toHaveTextContent('1')
    expect(screen.getByText('Redações').nextElementSibling).toHaveTextContent('1')

    fireEvent.click(
      screen.getByRole('button', { name: 'Ver trecho da evidência ev-1' }),
    )
    const drawer = await screen.findByRole('complementary', { name: 'Gaveta de evidência' })
    expect(drawer).toHaveTextContent('return repository.save(order);')
    const url = new URL(window.location.href)
    expect(url.searchParams.get('targetKind')).toBe('finding')
    expect(url.searchParams.get('targetKey')).toBe(FINDING_KEY)
    expect(url.searchParams.get('evidence')).toBe('ev-1')
    fireEvent.click(screen.getByRole('button', { name: 'Fechar evidência' }))
    expect(screen.queryByRole('complementary', { name: 'Gaveta de evidência' })).toBeNull()
    expect(screen.getByText('O achado aponta uma coleção sem paginação.')).toBeInTheDocument()
  })

  it('envia pergunta livre sem colocar pergunta/resposta na URL e limpa consentimento', async () => {
    const calls = installFetch({})
    renderAi(`/runs/${RUN_ID}/ai`)

    const input = await screen.findByLabelText('Pergunta sobre a análise')
    const ask = screen.getByRole('button', { name: 'Perguntar à IA' })
    expect(ask).toBeDisabled()
    fireEvent.change(input, { target: { value: 'O que a operação faz?' } })
    expect(ask).toBeDisabled()
    fireEvent.click(screen.getByRole('checkbox', { name: /Autorizo o envio/ }))
    expect(ask).toBeEnabled()
    fireEvent.click(ask)

    expect(
      await screen.findByRole('heading', { name: 'Resposta à pergunta' }),
    ).toBeInTheDocument()
    expect(screen.getByText(/Pergunta:/).parentElement).toHaveTextContent(
      'Pergunta: O que a operação faz?',
    )
    expect(screen.getByText('A operação salva o pedido no repositório.')).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: /Autorizo o envio/ })).not.toBeChecked()
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1)
    const post = calls.find((call) => call.method === 'POST')
    expect(post?.url).toBe(`/api/runs/${RUN_ID}/questions`)
    expect(JSON.parse(post?.body ?? '{}')).toEqual({
      question: 'O que a operação faz?',
      consent: true,
    })
    expect(window.location.search).toBe('')
    expect(window.location.href).not.toContain('O que a operação faz')
  })

  it('mostra erro de quota sem retry automático de POST', async () => {
    const calls = installFetch({
      questionError: {
        status: 429,
        body: { error: { code: 'AI_QUOTA_EXCEEDED', message: 'Quota diária de IA excedida' } },
      },
    })
    renderAi(`/runs/${RUN_ID}/ai`)

    const input = await screen.findByLabelText('Pergunta sobre a análise')
    fireEvent.change(input, { target: { value: 'Pergunta bloqueada?' } })
    fireEvent.click(screen.getByRole('checkbox', { name: /Autorizo o envio/ }))
    fireEvent.click(screen.getByRole('button', { name: 'Perguntar à IA' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Quota diária de IA excedida')
    expect(alert).toHaveTextContent('AI_QUOTA_EXCEEDED')
    expect(screen.getByText(/não há repetição automática/)).toBeInTheDocument()
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1)
    expect(screen.getByRole('checkbox', { name: /Autorizo o envio/ })).not.toBeChecked()
  })

  it('renderiza fallback explícito e conteúdo do modelo como texto puro', async () => {
    installFetch({
      explanation: {
        ...FALLBACK_ANSWER,
        gaps: ['<img src=x onerror=alert(1)> lacuna'],
      },
    })
    renderAi(
      `/runs/${RUN_ID}/ai?targetKind=finding&targetKey=${encodeURIComponent(FINDING_KEY)}`,
    )
    const consent = await screen.findByRole('checkbox', { name: /Autorizo o envio/ })
    fireEvent.click(consent)
    fireEvent.click(screen.getByRole('button', { name: 'Gerar explicação' }))

    expect(
      await screen.findByRole('heading', { name: 'Explicação do Achado' }),
    ).toBeInTheDocument()
    expect(await screen.findByText('não há evidência na análise')).toBeInTheDocument()
    expect(screen.getByText(/Sem evidência suficiente/)).toBeInTheDocument()
    expect(screen.queryByRole('list', { name: 'Afirmações da explicação' })).toBeNull()
    expect(screen.getByText('<img src=x onerror=alert(1)> lacuna')).toBeInTheDocument()
    expect(document.querySelector('img')).toBeNull()
  })

  it('não dispara geração automática por deep link e mostra caminhos quando não há alvo', async () => {
    const calls = installFetch({})
    renderAi(`/runs/${RUN_ID}/ai?targetKind=question&targetKey=ignorado`)

    expect(await screen.findByText(/Alvo selecionado/).catch(() => null)).toBeNull()
    expect(
      await screen.findByText(/Escolha um módulo, fluxo ou achado/),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Abrir Arquitetura' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Abrir Fluxos' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Abrir Achados' })).toBeInTheDocument()
    await waitFor(() => {
      expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0)
    })
  })
})
