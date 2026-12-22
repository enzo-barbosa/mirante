import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { GraphEdgeInput, GraphNodeInput } from '../lib/graphModel'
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

describe('GraphCanvas', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
    FakeWorker.last = null
  })

  it('envia o grafo ao Web Worker e renderiza as posições recebidas', async () => {
    vi.stubGlobal('Worker', FakeWorker)
    render(<GraphCanvas nodes={NODES} edges={EDGES} ariaLabel="Mapa de teste" />)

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
    expect(screen.getByText('1 achado')).toBeInTheDocument()
    expect(screen.getByLabelText('Tipo: OrderService, service, 1 achado')).toBeInTheDocument()
    expect(worker?.terminate).toHaveBeenCalled()
  })

  it('usa fallback determinístico quando o Worker falha', () => {
    vi.stubGlobal('Worker', FakeWorker)
    render(<GraphCanvas nodes={NODES} edges={EDGES} ariaLabel="Mapa de fallback" />)
    const worker = FakeWorker.last

    act(() => {
      worker?.onerror?.(new Event('error'))
    })

    expect(screen.getByRole('region', { name: 'Mapa de fallback' })).toBeInTheDocument()
    expect(screen.getByText('OrderService')).toBeInTheDocument()
  })
})
