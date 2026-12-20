export type ArchitectureView = 'overview' | 'module' | 'explore'
export type NeighborDirection = 'both' | 'out' | 'in'

export interface ArchitectureQuery {
  view: ArchitectureView
  module: string | null
  expand: string | null
  node: string | null
  evidence: string | null
  direction: NeighborDirection
  kind: string | null
  limit: number | null
}

export const DEFAULT_NEIGHBOR_LIMIT = 50
export const MAX_NEIGHBOR_LIMIT = 200

const MAX_KEY_LENGTH = 512
const MAX_KIND_LENGTH = 64

function cleanKey(value: string | null): string | null {
  if (!value || !value.trim() || value.length > MAX_KEY_LENGTH) return null
  return value
}

function cleanKind(value: string | null): string | null {
  if (!value) return null
  const trimmed = value.trim()
  if (!trimmed || trimmed.length > MAX_KIND_LENGTH) return null
  return trimmed
}

function parseLimit(value: string | null): number | null {
  if (!value || !/^\d+$/.test(value)) return null
  const parsed = Number(value)
  if (!Number.isInteger(parsed) || parsed < 1 || parsed > MAX_NEIGHBOR_LIMIT) return null
  return parsed
}

export function parseArchitectureQuery(search: string): ArchitectureQuery {
  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search)
  const rawView = params.get('view')
  const view: ArchitectureView =
    rawView === 'module' || rawView === 'explore' ? rawView : 'overview'
  const rawDirection = params.get('direction')
  const direction: NeighborDirection =
    rawDirection === 'out' || rawDirection === 'in' ? rawDirection : 'both'
  return {
    view,
    module: cleanKey(params.get('module')),
    expand: cleanKey(params.get('expand')),
    node: cleanKey(params.get('node')),
    evidence: cleanKey(params.get('evidence')),
    direction,
    kind: cleanKind(params.get('kind')),
    limit: parseLimit(params.get('limit')),
  }
}

export function architectureSearch(query: ArchitectureQuery): string {
  const params = new URLSearchParams()
  if (query.view !== 'overview') params.set('view', query.view)
  if (query.module) params.set('module', query.module)
  if (query.expand) params.set('expand', query.expand)
  if (query.node) params.set('node', query.node)
  if (query.evidence) params.set('evidence', query.evidence)
  if (query.direction !== 'both') params.set('direction', query.direction)
  if (query.kind) params.set('kind', query.kind)
  if (query.limit !== null && query.limit !== DEFAULT_NEIGHBOR_LIMIT) {
    params.set('limit', String(query.limit))
  }
  const search = params.toString()
  return search ? `?${search}` : ''
}

export function architecturePath(
  runId: string,
  query: ArchitectureQuery,
): string {
  return `/runs/${encodeURIComponent(runId)}/architecture${architectureSearch(query)}`
}

export function defaultArchitectureQuery(): ArchitectureQuery {
  return {
    view: 'overview',
    module: null,
    expand: null,
    node: null,
    evidence: null,
    direction: 'both',
    kind: null,
    limit: null,
  }
}

export function effectiveNeighborLimit(query: ArchitectureQuery): number {
  return query.limit ?? DEFAULT_NEIGHBOR_LIMIT
}
