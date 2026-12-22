import type { EdgeSummary, NodeSummary } from '../api/client'

export const GRAPH_NODE_WIDTH = 216
export const GRAPH_NODE_HEIGHT = 68

export interface GraphNodeData extends Record<string, unknown> {
  label: string
  sublabel: string
  kind: string
  badge: string | null
  findingBadge: string | null
  title: string
  unresolved: boolean
  selected: boolean
}

export interface GraphNodeInput {
  id: string
  width: number
  height: number
  data: GraphNodeData
}

export type EdgeTone = 'data' | 'call' | 'external' | 'structure' | 'cycle' | 'default'

export interface GraphEdgeData extends Record<string, unknown> {
  label: string
  kind: string
  tone: EdgeTone
  inferred: boolean
  async: boolean
  findingBadge: string | null
}

export interface GraphEdgeInput {
  id: string
  source: string
  target: string
  data: GraphEdgeData
}

export const NODE_KIND_LABELS: Record<string, string> = {
  module: 'Módulo',
  type: 'Tipo',
  function: 'Função',
  ui_component: 'Componente UI',
  endpoint: 'Endpoint',
  table: 'Tabela',
  external_service: 'Serviço externo',
  unresolved: 'Não resolvido',
}

export const EDGE_KIND_LABELS: Record<string, string> = {
  depends_on: 'depende de',
  extends: 'estende',
  implements: 'implementa',
  calls: 'chama',
  handled_by: 'tratado por',
  http_calls: 'chamada HTTP',
  reads: 'lê',
  writes: 'escreve',
  maps_to: 'mapeia para',
  calls_external: 'chamada externa',
  renders: 'renderiza',
}

const EDGE_TONES: Record<string, EdgeTone> = {
  reads: 'data',
  writes: 'data',
  maps_to: 'data',
  calls: 'call',
  handled_by: 'call',
  http_calls: 'call',
  renders: 'call',
  calls_external: 'external',
  depends_on: 'structure',
  implements: 'structure',
  extends: 'structure',
  cycle: 'cycle',
}

const EDGE_COLORS: Record<EdgeTone, string> = {
  data: '#f59e0b',
  call: '#38bdf8',
  external: '#f472b6',
  structure: '#94a3b8',
  cycle: '#f87171',
  default: '#cbd5e1',
}

export function nodeKindLabel(kind: string): string {
  return NODE_KIND_LABELS[kind] ?? kind
}

export function edgeKindLabel(kind: string): string {
  return EDGE_KIND_LABELS[kind] ?? kind
}

export function edgeTone(kind: string): EdgeTone {
  return EDGE_TONES[kind] ?? 'default'
}

export function edgeColor(kind: string): string {
  return EDGE_COLORS[edgeTone(kind)]
}

export function edgeLabel(kind: string, count?: number): string {
  const base = edgeKindLabel(kind)
  if (count === undefined) return base
  return `${base} ×${count}`
}

export function nodeIcon(kind: string): string {
  switch (kind) {
    case 'module':
      return '▣'
    case 'type':
      return '◈'
    case 'function':
      return 'ƒ'
    case 'ui_component':
      return '▤'
    case 'endpoint':
      return '⇄'
    case 'table':
      return '▦'
    case 'external_service':
      return '↗'
    case 'unresolved':
      return '?'
    default:
      return '•'
  }
}

export function graphNodeFromSummary(
  node: NodeSummary,
  options: {
    badge?: string | null
    findingBadge?: string | null
    selected?: boolean
    sublabel?: string
  } = {},
): GraphNodeInput {
  const sublabel =
    options.sublabel ??
    [nodeKindLabel(node.kind), node.layer].filter((value): value is string => Boolean(value)).join(' · ')
  return {
    id: node.key,
    width: GRAPH_NODE_WIDTH,
    height: GRAPH_NODE_HEIGHT,
    data: {
      label: node.name,
      sublabel,
      kind: node.kind,
      badge: options.badge ?? null,
      findingBadge: options.findingBadge ?? null,
      title: node.qualifiedName ?? node.key,
      unresolved: node.kind === 'unresolved',
      selected: options.selected ?? false,
    },
  }
}

export function graphEdgeFromSummary(
  edge: Pick<EdgeSummary, 'key' | 'kind' | 'fromKey' | 'toKey' | 'derivation'>,
  options: { label?: string; async?: boolean; findingBadge?: string | null } = {},
): GraphEdgeInput {
  const inferred = edge.derivation === 'inferred'
  const async = options.async ?? false
  const baseLabel = options.label ?? edgeKindLabel(edge.kind)
  const label = `${baseLabel}${inferred ? ' · inferida' : ''}${async ? ' · async' : ''}`
  return {
    id: edge.key,
    source: edge.fromKey,
    target: edge.toKey,
    data: {
      label,
      kind: edge.kind,
      tone: edgeTone(edge.kind),
      inferred,
      async,
      findingBadge: options.findingBadge ?? null,
    },
  }
}
