import type { EdgeSummary, NodeSummary } from '../api/client'

export const GRAPH_NODE_WIDTH = 252
export const GRAPH_NODE_HEIGHT = 72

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

export type GraphTheme = 'light' | 'dark'

const GRAPH_EDGE_COLORS: Record<GraphTheme, Record<EdgeTone, string>> = {
  light: {
    data: '#a16207',
    call: '#0b5c8f',
    external: '#be185d',
    structure: '#575147',
    cycle: '#a3261f',
    default: '#575147',
  },
  dark: {
    data: '#fbbf24',
    call: '#5cc8f5',
    external: '#f9a8d4',
    structure: '#a7b7c5',
    cycle: '#ff9b95',
    default: '#a7b7c5',
  },
}

export const GRAPH_CANVAS_PALETTES: Record<
  GraphTheme,
  { label: string; labelBg: string; grid: string }
> = {
  light: { label: '#1d1a16', labelBg: '#fffdf8', grid: '#d7cfc1' },
  dark: { label: '#e9f0f5', labelBg: '#111a22', grid: '#2a3a48' },
}

export const GRAPH_EDGE_TONES: Array<{ tone: EdgeTone; label: string }> = [
  { tone: 'data', label: 'Dados (lê, escreve, mapeia)' },
  { tone: 'call', label: 'Chamada (chama, HTTP, renderiza)' },
  { tone: 'external', label: 'Serviço externo' },
  { tone: 'structure', label: 'Estrutura (depende, estende, implementa)' },
  { tone: 'cycle', label: 'Ciclo' },
]

export function nodeKindLabel(kind: string): string {
  return NODE_KIND_LABELS[kind] ?? kind
}

export function edgeKindLabel(kind: string): string {
  return EDGE_KIND_LABELS[kind] ?? kind
}

export function edgeTone(kind: string): EdgeTone {
  return EDGE_TONES[kind] ?? 'default'
}

export function edgeColor(kind: string, theme: GraphTheme = 'light'): string {
  return GRAPH_EDGE_COLORS[theme][edgeTone(kind)]
}

export function edgeToneColor(tone: EdgeTone, theme: GraphTheme = 'light'): string {
  return GRAPH_EDGE_COLORS[theme][tone]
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
