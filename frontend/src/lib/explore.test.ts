import { describe, expect, it } from 'vitest'
import type { NeighborItem, NodeSummary } from '../api/client'
import {
  EXPLORE_HARD_NODE_LIMIT,
  EXPLORE_SOFT_NODE_LIMIT,
  emptyExploreGraph,
  mergeExploreGraph,
  toNodeSummary,
} from './explore'

function summary(index: number): NodeSummary {
  return {
    key: `function:java:Node${index}#m()`,
    kind: 'function',
    name: `m${index}`,
    qualifiedName: `Node${index}#m()`,
    layer: 'backend.service',
  }
}

function item(index: number, focusKey: string): NeighborItem {
  const neighbor = summary(index)
  return {
    direction: 'out',
    neighbor,
    edge: {
      key: `edge:${index}`,
      kind: 'calls',
      fromKey: focusKey,
      toKey: neighbor.key,
      discriminator: null,
      derivation: 'inferred',
      confidence: 'medium',
      heuristicId: 'heuristic',
      heuristicVersion: '1',
      attributes: { mode: index === 1 ? 'async' : 'sync' },
      evidenceIds: ['ev-1'],
    },
  }
}

describe('explore graph', () => {
  it('acumula foco, vizinhos e relações sem duplicar', () => {
    const focus = summary(0)
    const items = [item(1, focus.key), item(2, focus.key)]
    const first = mergeExploreGraph(emptyExploreGraph(), focus, items, false)
    expect(first.limit).toBe('none')
    expect(Object.keys(first.graph.nodes)).toHaveLength(3)
    expect(Object.keys(first.graph.edges)).toHaveLength(2)
    expect(first.graph.nodes[focus.key]).toEqual(toNodeSummary(focus))
    expect(first.graph.edges['edge:1'].attributes.mode).toBe('async')

    const again = mergeExploreGraph(first.graph, focus, items, false)
    expect(Object.keys(again.graph.nodes)).toHaveLength(3)
    expect(Object.keys(again.graph.edges)).toHaveLength(2)
  })

  it('respeita orçamento inicial e teto duro de nós', () => {
    const focus = summary(0)
    const many = Array.from({ length: 160 }, (_, index) => item(index + 1, focus.key))
    const soft = mergeExploreGraph(emptyExploreGraph(), focus, many, false)
    expect(soft.limit).toBe('soft')
    expect(Object.keys(soft.graph.nodes)).toHaveLength(EXPLORE_SOFT_NODE_LIMIT)
    expect(Object.keys(soft.graph.edges)).toHaveLength(EXPLORE_SOFT_NODE_LIMIT - 1)

    const huge = Array.from({ length: 405 }, (_, index) => item(index + 1, focus.key))
    const hard = mergeExploreGraph(emptyExploreGraph(), focus, huge, true)
    expect(hard.limit).toBe('hard')
    expect(Object.keys(hard.graph.nodes)).toHaveLength(EXPLORE_HARD_NODE_LIMIT)
    expect(Object.keys(hard.graph.edges)).toHaveLength(EXPLORE_HARD_NODE_LIMIT - 1)
  })

  it('limita relações quando os nós já existem', () => {
    const focus = summary(0)
    const neighbor = summary(1)
    const existingItems = Array.from({ length: 300 }, (_, index) => {
      const base = item(index + 1000, focus.key)
      return {
        ...base,
        neighbor,
        edge: { ...base.edge, toKey: neighbor.key },
      }
    })
    const base = mergeExploreGraph(emptyExploreGraph(), focus, existingItems, false)
    expect(base.limit).toBe('none')
    expect(Object.keys(base.graph.edges)).toHaveLength(300)

    const extra = item(999, focus.key)
    const next = mergeExploreGraph(
      base.graph,
      null,
      [{ ...extra, neighbor }],
      false,
    )
    expect(next.limit).toBe('soft')
    expect(Object.keys(next.graph.edges)).toHaveLength(300)
  })

  it('toNodeSummary remove campos extras do detalhe', () => {
    const detail = {
      ...summary(1),
      language: 'java',
      moduleKey: 'module:maven:x',
      parentKey: 'type:java:Node1',
      derivation: 'direct',
      confidence: null,
      metadata: {},
      evidence: [],
    }
    expect(toNodeSummary(detail)).toEqual(summary(1))
  })
})
