import { act, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { GraphEdgeInput, GraphNodeInput } from '../lib/graphModel'
import { ThemeProvider } from '../lib/ThemeProvider'
import { THEME_STORAGE_KEY } from '../lib/theme'
import { ThemeToggle } from './ThemeToggle'
import { GraphCanvas } from './GraphCanvas'

const NODES: GraphNodeInput[] = [
  {
    id: 'type:a',
    width: 216,
    height: 68,
    data: {
      label: 'OrderService',
      sublabel: 'Tipo · backend.service',
      kind: 'type',
      badge: 'service',
      findingBadge: '1 achado',
      title: 'com.example.OrderService',
      unresolved: false,
      selected: false,
    },
  },
  {
    id: 'table:b',
    width: 216,
    height: 68,
    data: {
      label: 'orders',
      sublabel: 'Tabela · backend.table',
      kind: 'table',
      badge: 'Tabela',
      findingBadge: null,
      title: 'public.orders',
      unresolved: false,
      selected: false,
    },
  },
]

const EDGES: GraphEdgeInput[] = [
  {
    id: 'edge:1',
    source: 'type:a',
    target: 'table:b',
    data: {
      label: 'mapeia para · inferida',
      kind: 'maps_to',
      tone: 'data',
      inferred: true,
      async: false,
      findingBadge: null,
    },
  },
]

function denseEdges(count: number): GraphEdgeInput[] {
  return Array.from({ length: count }, (_, index) => ({
    id: `edge:${index}`,
    source: 'type:a',
    target: 'table:b',
    data: {
      label: `chama ×${index + 1}`,
      kind: 'calls',
      tone: 'call',
      inferred: index % 2 === 0,
      async: false,
      findingBadge: null,
    },
  }))
}

interface PostedMessage {
  id: number
  request: { nodes: Array<{ id: string }>; edges: Array<{ id: string }> }
}

class FakeWorker {
  static last: FakeWorker | null = null
  onmessage: ((event: MessageEvent) => void) | null = null
  onerror: ((event: Event) => void) | null = null
  terminate = vi.fn()
  postMessage = vi.fn((message: PostedMessage) => {
    this.message = message
  })
  message: PostedMessage | null = null

  constructor() {
    FakeWorker.last = this
  }
}

function renderGraph(nodes = NODES, edges = EDGES, ariaLabel = 'Mapa de teste') {
  return render(
    <ThemeProvider>
      <GraphCanvas nodes={nodes} edges={edges} ariaLabel={ariaLabel} />
    </ThemeProvider>,
  )
}

describe('GraphCanvas', () => {
  beforeEach(() => {
    window.localStorage.clear()
    document.documentElement.removeAttribute('data-theme')
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
    FakeWorker.last = null
    window.localStorage.clear()
    document.documentElement.removeAttribute('data-theme')
  })

  it('envia o grafo ao Web Worker e renderiza as posições recebidas', async () => {
    vi.stubGlobal('Worker', FakeWorker)
    renderGraph()

    expect(screen.getByRole('status')).toHaveTextContent('Calculando layout determinístico…')
    const worker = FakeWorker.last
    expect(worker).not.toBeNull()
    expect(worker?.postMessage).toHaveBeenCalledTimes(1)
    const message = worker?.message
    expect(message?.request.nodes.map((node) => node.id)).toEqual(['table:b', 'type:a'].sort())
    expect(message?.request.edges.map((edge) => edge.id)).toEqual(['edge:1'])

    act(() => {
      worker?.onmessage?.({
        data: {
          id: message?.id,
          result: {
            positions: {
              'type:a': { x: 24, y: 24 },
              'table:b': { x: 24, y: 140 },
            },
          },
        },
      } as MessageEvent)
    })

    expect(screen.getByRole('region', { name: 'Mapa de teste' })).toBeInTheDocument()
    expect(screen.queryByRole('status')).toBeNull()
    expect(await screen.findByText('OrderService')).toBeInTheDocument()
    expect(screen.getByText('orders')).toBeInTheDocument()
    expect(
      within(screen.getByRole('region', { name: 'Mapa de teste' })).getByText('1 achado'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Tipo: OrderService, service, 1 achado')).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'Legenda do grafo' })).toBeInTheDocument()
    expect(worker?.terminate).toHaveBeenCalled()
  })

  it('usa fallback determinístico quando o Worker falha', () => {
    vi.stubGlobal('Worker', FakeWorker)
    renderGraph(NODES, EDGES, 'Mapa de fallback')
    const worker = FakeWorker.last

    act(() => {
      worker?.onerror?.(new Event('error'))
    })

    expect(screen.getByRole('region', { name: 'Mapa de fallback' })).toBeInTheDocument()
    expect(screen.getByText('OrderService')).toBeInTheDocument()
  })

  it('ativa modo compacto em grafos densos, permite alternar rótulos e legenda', () => {
    vi.stubGlobal('Worker', undefined)
    renderGraph(NODES, denseEdges(45), 'Mapa denso')

    expect(screen.getByText(/2 nós · 45 relações · modo compacto/)).toBeInTheDocument()
    const labelsButton = screen.getByRole('button', { name: 'Mostrar rótulos das relações' })
    fireEvent.click(labelsButton)
    expect(screen.getByText('2 nós · 45 relações')).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Ocultar rótulos das relações' }),
    ).toHaveAttribute('aria-pressed', 'true')

    const legend = screen.getByRole('region', { name: 'Legenda do grafo' })
    expect(legend).toHaveTextContent('Dados (lê, escreve, mapeia)')
    expect(legend).toHaveTextContent('inferida (tracejada)')
    expect(legend).toHaveTextContent('relação assíncrona')
    fireEvent.click(screen.getByRole('button', { name: 'Ocultar legenda' }))
    expect(screen.queryByRole('region', { name: 'Legenda do grafo' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'Mostrar legenda' }))
    expect(screen.getByRole('region', { name: 'Legenda do grafo' })).toBeInTheDocument()
  })

  it('reage ao tema resolvido e atualiza o canvas', () => {
    vi.stubGlobal('Worker', undefined)
    const { container } = render(
      <ThemeProvider>
        <ThemeToggle />
        <GraphCanvas nodes={NODES} edges={EDGES} ariaLabel="Mapa com tema" />
      </ThemeProvider>,
    )
    expect(container.querySelector('.graph-surface')).toHaveAttribute('data-theme', 'light')
    fireEvent.change(screen.getByLabelText('Tema'), { target: { value: 'dark' } })
    expect(container.querySelector('.graph-surface')).toHaveAttribute('data-theme', 'dark')
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')
  })
})
