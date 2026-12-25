/* eslint-disable react-refresh/only-export-components */
import { StrictMode, useEffect, useRef } from 'react'
import { createRoot } from 'react-dom/client'
import { GraphCanvas } from '../src/components/GraphCanvas'
import { RouterProvider } from '../src/lib/router'
import { ThemeProvider } from '../src/lib/ThemeProvider'
import type { GraphEdgeInput, GraphNodeInput } from '../src/lib/graphModel'
import { FlowsView } from '../src/pages/flows/FlowsView'
import '../src/index.css'

interface BenchResult {
  mode: 'graph' | 'flow'
  ms: number
  nodeCount: number
  edgeCount: number
  targetNodes: number
  targetEdges: number
  stepCount: number
  targetSteps: number
}

declare global {
  interface Window {
    __bench?: BenchResult
  }
}

const params = new URLSearchParams(window.location.search)
const mode = params.get('mode') === 'flow' ? 'flow' : 'graph'
const nodeTarget = Number(params.get('nodes') ?? '300')
const edgeTarget = Number(params.get('edges') ?? '600')
const stepTarget = Number(params.get('steps') ?? '256')
const startedAt = performance.now()

function markReady(result: BenchResult) {
  window.__bench = result
  document.body.dataset.benchReady = 'true'
}

function readyGraphResult(container: HTMLElement, expectedNodes: number, expectedEdges: number) {
  const nodeCount = container.querySelectorAll('.react-flow__node').length
  const edgeCount = container.querySelectorAll('.react-flow__edge').length
  if (nodeCount !== expectedNodes || edgeCount !== expectedEdges) return null
  return {
    mode: 'graph' as const,
    ms: Math.round((performance.now() - startedAt) * 10) / 10,
    nodeCount,
    edgeCount,
    targetNodes: expectedNodes,
    targetEdges: expectedEdges,
    stepCount: 0,
    targetSteps: 0,
  }
}

function makeGraph(nodes: number, edges: number) {
  const kinds = ['type', 'function', 'endpoint', 'table', 'external_service', 'unresolved']
  const edgeKinds = ['calls', 'writes', 'calls_external', 'depends_on', 'maps_to']
  const graphNodes: GraphNodeInput[] = Array.from({ length: nodes }, (_, index) => {
    const kind = kinds[index % kinds.length]
    return {
      id: `n${index}`,
      width: 216,
      height: 68,
      data: {
        label: `Node ${index}`,
        sublabel: `Tipo · ${index}`,
        kind,
        badge: index === 0 ? 'entrada' : 'principal',
        title: `node ${index}`,
        unresolved: kind === 'unresolved',
        selected: false,
      },
    }
  })
  const graphEdges: GraphEdgeInput[] = Array.from({ length: edges }, (_, index) => {
    const source = index % nodes
    const layer = Math.floor(index / nodes)
    const offset = 1 + (layer % Math.max(1, nodes - 1))
    const target = (source + offset) % nodes
    const kind = edgeKinds[index % edgeKinds.length]
    return {
      id: `e${index}`,
      source: `n${source}`,
      target: `n${target}`,
      data: {
        label: kind,
        kind,
        tone: kind === 'writes' ? 'data' : kind === 'calls_external' ? 'external' : 'call',
        inferred: index % 5 === 0,
        async: index % 7 === 0,
      },
    }
  })
  return { graphNodes, graphEdges }
}

function GraphBench({
  nodes,
  edges,
}: {
  nodes: GraphNodeInput[]
  edges: GraphEdgeInput[]
}) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  useEffect(() => {
    const container = containerRef.current
    if (!container) return
    const check = () => {
      const result = readyGraphResult(container, nodes.length, edges.length)
      if (!result) return false
      markReady(result)
      return true
    }
    if (check()) return
    const observer = new MutationObserver(() => {
      if (check()) observer.disconnect()
    })
    observer.observe(container, { childList: true, subtree: true })
    const interval = window.setInterval(() => {
      if (check()) window.clearInterval(interval)
    }, 20)
    return () => {
      observer.disconnect()
      window.clearInterval(interval)
    }
  }, [nodes, edges])
  return (
    <div ref={containerRef}>
      <GraphCanvas nodes={nodes} edges={edges} ariaLabel="Benchmark de grafo" />
    </div>
  )
}

function summary(key: string, kind: string, name: string, layer: string) {
  return { key, kind, name, qualifiedName: `com.example.${name}`, layer }
}

function makeFlow(steps: number) {
  const key = 'bench-flow'
  const entry = 'endpoint:http:POST:/bench'
  const flowSteps = Array.from({ length: steps }, (_, index) => {
    const depth = index === 0 ? 0 : ((index - 1) % 24) + 1
    const parentStepKey = index === 0 ? null : depth === 1 ? 's0' : `s${index - 1}`
    const nodeKey = index === 0 ? entry : `function:java:com.example.Node${index}#m()`
    const previousKey =
      index === 0
        ? null
        : depth === 1
          ? entry
          : `function:java:com.example.Node${index - 1}#m()`
    const viaEdge =
      index === 0
        ? null
        : {
            key: `edge:${index}`,
            kind: 'calls',
            fromKey: previousKey,
            toKey: nodeKey,
            discriminator: null,
            derivation: index % 5 === 0 ? 'inferred' : 'resolved',
            attributes: index % 7 === 0 ? { mode: 'async' } : { mode: 'sync' },
          }
    return {
      stepKey: `s${index}`,
      parentStepKey,
      nodeKey,
      viaEdgeKey: viaEdge?.key ?? null,
      depth,
      branchIndex: 0,
      isPrimary: true,
      cycleTargetStepKey: null,
      node:
        index === 0
          ? summary(entry, 'endpoint', 'POST /bench', 'backend.endpoint')
          : summary(nodeKey, 'function', `m${index}`, 'backend.service'),
      viaEdge,
    }
  })
  return {
    summary: {
      key,
      entryNodeKey: entry,
      scope: 'backend',
      builderVersion: '1',
      truncated: false,
      stepCount: flowSteps.length,
      entryNode: flowSteps[0].node,
    },
    detail: {
      key,
      entryNodeKey: entry,
      scope: 'backend',
      builderVersion: '1',
      truncated: false,
      stepCount: flowSteps.length,
      entryNode: flowSteps[0].node,
      steps: flowSteps,
    },
  }
}

function fakeResponse(body: unknown) {
  return Promise.resolve({
    ok: true,
    status: 200,
    text: () => Promise.resolve(JSON.stringify(body)),
  } as Response)
}

function installFlowFetch(steps: number) {
  const flow = makeFlow(steps)
  window.fetch = async (input: RequestInfo | URL) => {
    const url = typeof input === 'string' ? input : input.toString()
    if (url.includes('/flows/detail')) return fakeResponse(flow.detail)
    if (url.endsWith('/flows')) return fakeResponse({ total: 1, items: [flow.summary] })
    return Promise.resolve({
      ok: false,
      status: 404,
      text: () => Promise.resolve(JSON.stringify({ error: { code: 'NOT_FOUND' } })),
    } as Response)
  }
}

function FlowBench({ steps }: { steps: number }) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  useEffect(() => {
    const container = containerRef.current
    if (!container) return
    const expectedEdges = Math.max(0, steps - 1)
    const check = () => {
      const stepCount = container.querySelectorAll('.flow-step').length
      const graphStepCount = container.querySelectorAll('.react-flow__node').length
      const graphEdgeCount = container.querySelectorAll('.react-flow__edge').length
      if (
        stepCount !== steps ||
        graphStepCount !== steps ||
        graphEdgeCount !== expectedEdges
      ) {
        return false
      }
      markReady({
        mode: 'flow',
        ms: Math.round((performance.now() - startedAt) * 10) / 10,
        nodeCount: graphStepCount,
        edgeCount: graphEdgeCount,
        targetNodes: steps,
        targetEdges: expectedEdges,
        stepCount,
        targetSteps: steps,
      })
      return true
    }
    if (check()) return
    const observer = new MutationObserver(() => {
      if (check()) observer.disconnect()
    })
    observer.observe(container, { childList: true, subtree: true })
    const interval = window.setInterval(() => {
      if (check()) window.clearInterval(interval)
    }, 20)
    return () => {
      observer.disconnect()
      window.clearInterval(interval)
    }
  }, [steps])
  return (
    <div ref={containerRef}>
      <FlowsView runId="bench-run" />
    </div>
  )
}

const rootElement = document.getElementById('root')
if (!rootElement) throw new Error('Elemento #root ausente')

if (mode === 'flow') {
  installFlowFetch(stepTarget)
  createRoot(rootElement).render(
    <StrictMode>
      <ThemeProvider>
        <RouterProvider>
          <FlowBench steps={stepTarget} />
        </RouterProvider>
      </ThemeProvider>
    </StrictMode>,
  )
} else {
  const { graphNodes, graphEdges } = makeGraph(nodeTarget, edgeTarget)
  createRoot(rootElement).render(
    <StrictMode>
      <ThemeProvider>
        <GraphBench nodes={graphNodes} edges={graphEdges} />
      </ThemeProvider>
    </StrictMode>,
  )
}
