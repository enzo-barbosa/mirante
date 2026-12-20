import { describe, expect, it } from 'vitest'
import {
  buildElkGraph,
  computeElkLayout,
  fallbackLayout,
  normalizeLayoutRequest,
} from './layout'
import type { LayoutRequest } from './layout'

const REQUEST: LayoutRequest = {
  nodes: [
    { id: 'b', width: 200, height: 60 },
    { id: 'a', width: 200, height: 60 },
    { id: 'c', width: 200, height: 60 },
  ],
  edges: [
    { id: 'e2', source: 'b', target: 'c' },
    { id: 'e1', source: 'a', target: 'b' },
    { id: 'self', source: 'a', target: 'a' },
    { id: 'missing', source: 'a', target: 'nope' },
  ],
}

describe('layout determinístico', () => {
  it('normaliza ordem, remove duplicados e relações inválidas', () => {
    const normalized = normalizeLayoutRequest(REQUEST)
    expect(normalized.nodes.map((node) => node.id)).toEqual(['a', 'b', 'c'])
    expect(normalized.edges).toEqual([
      { id: 'e1', source: 'a', target: 'b' },
      { id: 'e2', source: 'b', target: 'c' },
    ])
    const graph = buildElkGraph(REQUEST)
    expect(graph.layoutOptions?.['elk.algorithm']).toBe('layered')
    expect(graph.layoutOptions?.['elk.direction']).toBe('DOWN')
    expect(graph.children?.map((child) => child.id)).toEqual(['a', 'b', 'c'])
  })

  it('fallback em camadas é determinístico e independente da ordem de entrada', () => {
    const first = fallbackLayout(REQUEST)
    const reversed = fallbackLayout({
      nodes: [...REQUEST.nodes].reverse(),
      edges: [...REQUEST.edges].reverse(),
    })
    expect(reversed).toEqual(first)
    expect(first.positions.a).toEqual({ x: 24, y: 24 })
    expect(first.positions.b).toEqual({ x: 24, y: 140 })
    expect(first.positions.c).toEqual({ x: 24, y: 256 })
    expect(fallbackLayout({ nodes: [], edges: [] }).positions).toEqual({})
  })

  it('ELK produz posições determinísticas para a mesma entrada', async () => {
    const first = await computeElkLayout(REQUEST)
    const reversed = await computeElkLayout({
      nodes: [...REQUEST.nodes].reverse(),
      edges: [...REQUEST.edges].reverse(),
    })
    expect(reversed).toEqual(first)
    expect(Object.keys(first.positions)).toEqual(['a', 'b', 'c'])
    for (const position of Object.values(first.positions)) {
      expect(Number.isFinite(position.x)).toBe(true)
      expect(Number.isFinite(position.y)).toBe(true)
    }
    expect(first.positions.b.y).toBeGreaterThan(first.positions.a.y)
    expect(first.positions.c.y).toBeGreaterThan(first.positions.b.y)
  })

  it('retorna posições vazias sem nós', async () => {
    await expect(computeElkLayout({ nodes: [], edges: [] })).resolves.toEqual({ positions: {} })
  })
})
