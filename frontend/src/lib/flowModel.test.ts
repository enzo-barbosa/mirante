import { describe, expect, it } from 'vitest'
import type { FlowDetail, FlowStepView } from '../api/client'
import { indexFindings } from './findingsModel'
import { buildFlowGraph, flowEdgeLabel, flowStepBadge } from './flowModel'

const STEP_KEYS = {
  root: 'endpoint:http:POST:/api/orders',
  primary: 'function:java:com.example.OrderController#create()',
  unresolved: 'unresolved:java:dynamic:abcdef',
  cycle: 'function:java:com.example.OrderService#place()',
  external: 'external_service:http:https://payments.example.com',
}

function summary(key: string, kind: string, name: string) {
  return {
    key,
    kind,
    name,
    qualifiedName: `com.example.${name}`,
    layer: kind === 'external_service' ? 'external' : 'backend.service',
  }
}

function step(overrides: Partial<FlowStepView> = {}): FlowStepView {
  return {
    stepKey: 's0',
    parentStepKey: null,
    nodeKey: STEP_KEYS.root,
    viaEdgeKey: null,
    depth: 0,
    branchIndex: 0,
    isPrimary: true,
    cycleTargetStepKey: null,
    node: summary(STEP_KEYS.root, 'endpoint', 'POST /api/orders'),
    viaEdge: null,
    ...overrides,
  }
}

const DETAIL: FlowDetail = {
  key: 'flow:backend:abc',
  entryNodeKey: STEP_KEYS.root,
  scope: 'backend',
  builderVersion: '1',
  truncated: true,
  stepCount: 5,
  entryNode: summary(STEP_KEYS.root, 'endpoint', 'POST /api/orders'),
  steps: [
    step(),
    step({
      stepKey: 's1',
      parentStepKey: 's0',
      nodeKey: STEP_KEYS.primary,
      viaEdgeKey: 'edge:1',
      depth: 1,
      node: summary(STEP_KEYS.primary, 'function', 'create'),
      viaEdge: {
        key: 'edge:1',
        kind: 'calls',
        fromKey: STEP_KEYS.root,
        toKey: STEP_KEYS.primary,
        discriminator: null,
        derivation: 'resolved',
        attributes: { mode: 'async' },
      },
    }),
    step({
      stepKey: 's2',
      parentStepKey: 's1',
      nodeKey: STEP_KEYS.unresolved,
      viaEdgeKey: 'edge:2',
      depth: 2,
      branchIndex: 1,
      isPrimary: false,
      node: summary(STEP_KEYS.unresolved, 'unresolved', 'dynamic'),
      viaEdge: {
        key: 'edge:2',
        kind: 'calls',
        fromKey: STEP_KEYS.primary,
        toKey: STEP_KEYS.unresolved,
        discriminator: null,
        derivation: 'inferred',
        attributes: { mode: 'sync' },
      },
    }),
    step({
      stepKey: 's3',
      parentStepKey: 's1',
      nodeKey: STEP_KEYS.cycle,
      viaEdgeKey: 'edge:3',
      depth: 2,
      branchIndex: 2,
      isPrimary: false,
      cycleTargetStepKey: 's1',
      node: summary(STEP_KEYS.cycle, 'function', 'place'),
      viaEdge: {
        key: 'edge:3',
        kind: 'calls',
        fromKey: STEP_KEYS.primary,
        toKey: STEP_KEYS.cycle,
        discriminator: null,
        derivation: 'resolved',
        attributes: {},
      },
    }),
    step({
      stepKey: 's4',
      parentStepKey: 's1',
      nodeKey: STEP_KEYS.external,
      viaEdgeKey: 'edge:4',
      depth: 2,
      branchIndex: 3,
      isPrimary: false,
      node: summary(STEP_KEYS.external, 'external_service', 'payments.example.com'),
      viaEdge: {
        key: 'edge:4',
        kind: 'calls_external',
        fromKey: STEP_KEYS.primary,
        toKey: STEP_KEYS.external,
        discriminator: null,
        derivation: 'inferred',
        attributes: { protocol: 'https' },
      },
    }),
  ],
}

describe('flowModel', () => {
  it('mapeia badges de entrada, principal, ramo e ciclo', () => {
    expect(flowStepBadge(DETAIL.steps[0])).toBe('entrada')
    expect(flowStepBadge(DETAIL.steps[1])).toBe('principal')
    expect(flowStepBadge(DETAIL.steps[2])).toBe('ramo 1')
    expect(flowStepBadge(DETAIL.steps[3])).toBe('ciclo')
    expect(flowStepBadge(DETAIL.steps[4])).toBe('ramo 3')
  })

  it('rotula relações com inferida e async sem perder o kind', () => {
    expect(flowEdgeLabel(DETAIL.steps[1].viaEdge!)).toBe('chama · async')
    expect(flowEdgeLabel(DETAIL.steps[2].viaEdge!)).toBe('chama · inferida')
    expect(flowEdgeLabel(DETAIL.steps[4].viaEdge!)).toBe(
      'chamada externa · inferida',
    )
  })

  it('constrói nós por passo e relações com ciclo, seleção e unresolved', () => {
    const graph = buildFlowGraph(DETAIL, 's2')
    expect(graph.nodes.map((node) => node.id)).toEqual(['s0', 's1', 's2', 's3', 's4'])
    expect(graph.nodes[0].data.badge).toBe('entrada')
    expect(graph.nodes[2].data.selected).toBe(true)
    expect(graph.nodes[2].data.unresolved).toBe(true)
    expect(graph.nodes[3].data.badge).toBe('ciclo')
    expect(graph.nodes[4].data.kind).toBe('external_service')

    expect(graph.edges.map((edge) => edge.id)).toEqual([
      's1:edge:1',
      's2:edge:2',
      's3:edge:3',
      'cycle:s3:s1',
      's4:edge:4',
    ])
    expect(graph.edges[0].data).toMatchObject({
      label: 'chama · async',
      inferred: false,
      async: true,
      tone: 'call',
    })
    expect(graph.edges[1].data).toMatchObject({
      label: 'chama · inferida',
      inferred: true,
    })
    const cycleEdge = graph.edges[3]
    expect(cycleEdge.source).toBe('s3')
    expect(cycleEdge.target).toBe('s1')
    expect(cycleEdge.data).toMatchObject({
      label: 'ciclo · retorno',
      kind: 'cycle',
      tone: 'cycle',
    })
  })

  it('marca passos com badge de achados por nó/aresta sem duplicar achado', () => {
    const index = indexFindings([
      {
        key: 'finding:PERF-001:a',
        ruleId: 'PERF-001',
        ruleVersion: '1',
        category: 'risk_pattern',
        confidence: 'high',
        title: 't',
        summary: 's',
        anchors: { nodeKeys: [STEP_KEYS.primary], edgeKeys: ['edge:1'], flowKeys: ['flow:backend:abc'] },
        evidenceIds: ['ev-1'],
        assumptions: [],
        verification: ['v'],
        recommendation: { action: 'a', expectedBenefit: 'b', risks: [] },
        refutation: [],
        inputs: {},
      },
      {
        key: 'finding:PERF-002:b',
        ruleId: 'PERF-002',
        ruleVersion: '1',
        category: 'risk_pattern',
        confidence: 'medium',
        title: 't2',
        summary: 's2',
        anchors: { nodeKeys: [STEP_KEYS.external], edgeKeys: [], flowKeys: [] },
        evidenceIds: ['ev-2'],
        assumptions: [],
        verification: ['v'],
        recommendation: { action: 'a', expectedBenefit: 'b', risks: [] },
        refutation: [],
        inputs: {},
      },
    ])
    const graph = buildFlowGraph(DETAIL, null, index)
    expect(graph.nodes[1].data.findingBadge).toBe('1 achado')
    expect(graph.nodes[2].data.findingBadge).toBeNull()
    expect(graph.nodes[4].data.findingBadge).toBe('1 achado')
    expect(graph.edges[0].data.findingBadge).toBe('1 achado')
    expect(graph.edges[1].data.findingBadge).toBeNull()
  })

  it('inclui passo de ciclo sem viaEdge como relação de ciclo', () => {
    const detail: FlowDetail = {
      ...DETAIL,
      steps: [
        DETAIL.steps[0],
        step({
          stepKey: 's1',
          parentStepKey: 's0',
          nodeKey: STEP_KEYS.cycle,
          cycleTargetStepKey: 's0',
          branchIndex: 1,
          isPrimary: false,
          node: summary(STEP_KEYS.cycle, 'function', 'place'),
        }),
      ],
    }
    const graph = buildFlowGraph(detail, null)
    expect(graph.edges).toHaveLength(2)
    expect(graph.edges[0]).toMatchObject({
      id: 'step:s1',
      source: 's0',
      target: 's1',
      data: { label: 'ciclo', kind: 'cycle' },
    })
    expect(graph.edges[1]).toMatchObject({
      id: 'cycle:s1:s0',
      source: 's1',
      target: 's0',
    })
  })
})
