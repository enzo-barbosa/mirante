import type { AiTargetKind } from '../api/client'

export interface AiQuery {
  targetKind: AiTargetKind | null
  targetKey: string | null
  evidence: string | null
}

const MAX_KEY_LENGTH = 512
const TARGET_KINDS = new Set<string>(['module', 'flow', 'finding'])

function cleanKey(value: string | null): string | null {
  if (!value || !value.trim() || value.length > MAX_KEY_LENGTH) return null
  return value
}

function cleanKind(value: string | null): AiTargetKind | null {
  if (!value) return null
  return TARGET_KINDS.has(value) ? (value as AiTargetKind) : null
}

export function defaultAiQuery(): AiQuery {
  return { targetKind: null, targetKey: null, evidence: null }
}

export function parseAiQuery(search: string): AiQuery {
  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search)
  const kind = cleanKind(params.get('targetKind'))
  const key = cleanKey(params.get('targetKey'))
  const validTarget = kind && key ? { targetKind: kind, targetKey: key } : { targetKind: null, targetKey: null }
  return {
    ...validTarget,
    evidence: cleanKey(params.get('evidence')),
  }
}

export function aiSearch(query: AiQuery): string {
  const params = new URLSearchParams()
  if (query.targetKind && query.targetKey) {
    params.set('targetKind', query.targetKind)
    params.set('targetKey', query.targetKey)
  }
  if (query.evidence) params.set('evidence', query.evidence)
  const search = params.toString()
  return search ? `?${search}` : ''
}

export function aiPath(runId: string, query: AiQuery): string {
  return `/runs/${encodeURIComponent(runId)}/ai${aiSearch(query)}`
}
