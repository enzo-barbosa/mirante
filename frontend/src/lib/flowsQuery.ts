export interface FlowsQuery {
  flow: string | null
  step: string | null
  evidence: string | null
}

const MAX_KEY_LENGTH = 512

function cleanKey(value: string | null): string | null {
  if (!value || !value.trim() || value.length > MAX_KEY_LENGTH) return null
  return value
}

export function defaultFlowsQuery(): FlowsQuery {
  return { flow: null, step: null, evidence: null }
}

export function parseFlowsQuery(search: string): FlowsQuery {
  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search)
  return {
    flow: cleanKey(params.get('flow')),
    step: cleanKey(params.get('step')),
    evidence: cleanKey(params.get('evidence')),
  }
}

export function flowsSearch(query: FlowsQuery): string {
  const params = new URLSearchParams()
  if (query.flow) params.set('flow', query.flow)
  if (query.step) params.set('step', query.step)
  if (query.evidence) params.set('evidence', query.evidence)
  const search = params.toString()
  return search ? `?${search}` : ''
}

export function flowsPath(runId: string, query: FlowsQuery): string {
  return `/runs/${encodeURIComponent(runId)}/flows${flowsSearch(query)}`
}
