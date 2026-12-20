import type { NeighborItem, NodeSummary } from '../api/client'

export const EXPLORE_SOFT_NODE_LIMIT = 150
export const EXPLORE_SOFT_EDGE_LIMIT = 300
export const EXPLORE_HARD_NODE_LIMIT = 400
export const EXPLORE_HARD_EDGE_LIMIT = 800

export interface ExploreEdge {
  key: string
  kind: string
  fromKey: string
  toKey: string
  derivation: string
  attributes: Record<string, unknown>
}

export interface ExploreGraph {
  nodes: Record<string, NodeSummary>
  edges: Record<string, ExploreEdge>
}

export type ExploreLimit = 'none' | 'soft' | 'hard'

export interface ExploreMergeResult {
  graph: ExploreGraph
  limit: ExploreLimit
}

export function emptyExploreGraph(): ExploreGraph {
  return { nodes: {}, edges: {} }
}

export function toNodeSummary(node: NodeSummary): NodeSummary {
  return {
    key: node.key,
    kind: node.kind,
    name: node.name,
    qualifiedName: node.qualifiedName,
    layer: node.layer,
  }
}

export function mergeExploreGraph(
  current: ExploreGraph,
  focus: NodeSummary | null,
  items: NeighborItem[],
  extended: boolean,
): ExploreMergeResult {
  const nodeCap = extended ? EXPLORE_HARD_NODE_LIMIT : EXPLORE_SOFT_NODE_LIMIT
  const edgeCap = extended ? EXPLORE_HARD_EDGE_LIMIT : EXPLORE_SOFT_EDGE_LIMIT
  const nodes: Record<string, NodeSummary> = { ...current.nodes }
  const edges: Record<string, ExploreEdge> = { ...current.edges }
  let limit: ExploreLimit = 'none'

  const markLimited = () => {
    if (limit !== 'hard') limit = extended ? 'hard' : 'soft'
  }

  if (focus && !nodes[focus.key]) {
    if (Object.keys(nodes).length < nodeCap) {
      nodes[focus.key] = toNodeSummary(focus)
    } else {
      markLimited()
    }
  }

  for (const item of items) {
    if (!nodes[item.neighbor.key]) {
      if (Object.keys(nodes).length < nodeCap) {
        nodes[item.neighbor.key] = toNodeSummary(item.neighbor)
      } else {
        markLimited()
      }
    }
    if (edges[item.edge.key]) continue
    if (
      nodes[item.edge.fromKey] &&
      nodes[item.edge.toKey] &&
      Object.keys(edges).length < edgeCap
    ) {
      edges[item.edge.key] = {
        key: item.edge.key,
        kind: item.edge.kind,
        fromKey: item.edge.fromKey,
        toKey: item.edge.toKey,
        derivation: item.edge.derivation,
        attributes: item.edge.attributes,
      }
    } else {
      markLimited()
    }
  }

  return { graph: { nodes, edges }, limit }
}
