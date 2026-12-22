export interface FindingsQuery {
  finding: string | null
  evidence: string | null
}

const MAX_KEY_LENGTH = 512

function cleanKey(value: string | null): string | null {
  if (!value || !value.trim() || value.length > MAX_KEY_LENGTH) return null
  return value
}

export function defaultFindingsQuery(): FindingsQuery {
  return { finding: null, evidence: null }
}

export function parseFindingsQuery(search: string): FindingsQuery {
  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search)
  return {
    finding: cleanKey(params.get('finding')),
    evidence: cleanKey(params.get('evidence')),
  }
}

export function findingsSearch(query: FindingsQuery): string {
  const params = new URLSearchParams()
  if (query.finding) params.set('finding', query.finding)
  if (query.evidence) params.set('evidence', query.evidence)
  const search = params.toString()
  return search ? `?${search}` : ''
}

export function findingsPath(runId: string, query: FindingsQuery): string {
  return `/runs/${encodeURIComponent(runId)}/findings${findingsSearch(query)}`
}
