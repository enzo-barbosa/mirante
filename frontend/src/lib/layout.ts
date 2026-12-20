import ELK from 'elkjs/lib/elk.bundled.js'
import type { ElkNode } from 'elkjs/lib/elk-api'

export interface LayoutNodeInput {
  id: string
  width: number
  height: number
}

export interface LayoutEdgeInput {
  id: string
  source: string
  target: string
}

export interface LayoutRequest {
  nodes: LayoutNodeInput[]
  edges: LayoutEdgeInput[]
}

export interface LayoutPosition {
  x: number
  y: number
}

export interface LayoutResult {
  positions: Record<string, LayoutPosition>
}

export interface LayoutEngine {
  layout(graph: ElkNode): Promise<ElkNode>
}

function compareIds(left: string, right: string): number {
  return left < right ? -1 : left > right ? 1 : 0
}

export function normalizeLayoutRequest(request: LayoutRequest): LayoutRequest {
  const nodesById = new Map<string, LayoutNodeInput>()
  for (const node of request.nodes) {
    if (!node.id) continue
    nodesById.set(node.id, {
      id: node.id,
      width: Math.max(1, Math.round(node.width)),
      height: Math.max(1, Math.round(node.height)),
    })
  }
  const nodes = [...nodesById.values()].sort((left, right) => compareIds(left.id, right.id))
  const edgesById = new Map<string, LayoutEdgeInput>()
  for (const edge of request.edges) {
    if (
      !edge.id ||
      edge.source === edge.target ||
      !nodesById.has(edge.source) ||
      !nodesById.has(edge.target)
    ) {
      continue
    }
    edgesById.set(edge.id, {
      id: edge.id,
      source: edge.source,
      target: edge.target,
    })
  }
  const edges = [...edgesById.values()].sort((left, right) => compareIds(left.id, right.id))
  return { nodes, edges }
}

export function buildElkGraph(request: LayoutRequest): ElkNode {
  const normalized = normalizeLayoutRequest(request)
  return {
    id: 'root',
    layoutOptions: {
      'elk.algorithm': 'layered',
      'elk.direction': 'DOWN',
      'elk.layered.spacing.nodeNodeBetweenLayers': '56',
      'elk.spacing.nodeNode': '32',
      'elk.layered.considerModelOrder.strategy': 'NODES_AND_EDGES',
      'elk.layered.nodePlacement.strategy': 'NETWORK_SIMPLEX',
      'elk.padding': '[top=24,left=24,bottom=24,right=24]',
      'elk.randomSeed': '1',
    },
    children: normalized.nodes.map((node) => ({
      id: node.id,
      width: node.width,
      height: node.height,
    })),
    edges: normalized.edges.map((edge) => ({
      id: edge.id,
      sources: [edge.source],
      targets: [edge.target],
    })),
  }
}

export async function computeElkLayout(
  request: LayoutRequest,
  engine?: LayoutEngine,
): Promise<LayoutResult> {
  const normalized = normalizeLayoutRequest(request)
  if (normalized.nodes.length === 0) return { positions: {} }
  const graph = buildElkGraph(normalized)
  const laidOut = await (engine ?? new ELK()).layout(graph)
  const positions: Record<string, LayoutPosition> = {}
  for (const child of laidOut.children ?? []) {
    if (typeof child.id === 'string') {
      positions[child.id] = {
        x: Math.round(child.x ?? 0),
        y: Math.round(child.y ?? 0),
      }
    }
  }
  for (const node of normalized.nodes) {
    if (!positions[node.id]) positions[node.id] = { x: 0, y: 0 }
  }
  return { positions }
}

/** Layout determinístico de fallback (jsdom/sem Worker): camadas por caminho mais longo. */
export function fallbackLayout(request: LayoutRequest): LayoutResult {
  const normalized = normalizeLayoutRequest(request)
  if (normalized.nodes.length === 0) return { positions: {} }
  const layers = new Map<string, number>(normalized.nodes.map((node) => [node.id, 0]))
  for (let pass = 0; pass < normalized.nodes.length; pass++) {
    let changed = false
    for (const edge of normalized.edges) {
      const sourceLayer = layers.get(edge.source) ?? 0
      const targetLayer = layers.get(edge.target) ?? 0
      if (targetLayer < sourceLayer + 1) {
        layers.set(edge.target, sourceLayer + 1)
        changed = true
      }
    }
    if (!changed) break
  }
  const byLayer = new Map<number, LayoutNodeInput[]>()
  for (const node of normalized.nodes) {
    const layer = layers.get(node.id) ?? 0
    const items = byLayer.get(layer) ?? []
    items.push(node)
    byLayer.set(layer, items)
  }
  const positions: Record<string, LayoutPosition> = {}
  let top = 24
  for (const layer of [...byLayer.keys()].sort((left, right) => left - right)) {
    const items = byLayer
      .get(layer)!
      .slice()
      .sort((left, right) => compareIds(left.id, right.id))
    let left = 24
    let maxHeight = 0
    for (const node of items) {
      positions[node.id] = { x: left, y: top }
      left += node.width + 32
      maxHeight = Math.max(maxHeight, node.height)
    }
    top += maxHeight + 56
  }
  return { positions }
}
