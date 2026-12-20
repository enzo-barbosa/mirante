export const FACTS_VERSION = 'v0'
export const WORKER_ID = 'ts-analyzer'
export const WORKER_VERSION = '0.1.0'
export const LANGUAGE = 'typescript'

export const MAX_TEXT_FILE_BYTES = 1024 * 1024
export const MAX_FRONTEND_FILES = 5000

export type SourceType = 'code' | 'config' | 'migration' | 'manifest'

export interface EvidenceFact {
  path: string
  startLine: number
  startCol: number
  endLine: number
  endCol: number
  sourceType: SourceType
  note?: string
}

export interface NodeFact {
  key: string
  kind: string
  name: string
  qualifiedName?: string
  language?: string
  moduleKey?: string
  parentKey?: string
  derivation: string
  confidence?: string
  metadata: Record<string, unknown>
  evidence: EvidenceFact[]
}

export interface EdgeFact {
  key: string
  kind: string
  fromKey: string
  toKey: string
  discriminator: string
  derivation: string
  confidence?: string
  heuristicId?: string
  heuristicVersion?: string
  attributes: Record<string, unknown>
  evidence: EvidenceFact[]
}

export interface HttpCallFact {
  callerKey: string
  httpMethod: string
  url: string
  urlKind: 'literal' | 'template' | 'dynamic'
  evidence: EvidenceFact[]
}

export interface DiagnosticFact {
  code: string
  severity: 'info' | 'warning' | 'error'
  message: string
  path?: string
  startLine?: number
  startCol?: number
  endLine?: number
  endCol?: number
  details?: Record<string, unknown>
}

export interface CoverageFact {
  metrics: Record<string, number>
}

export interface FactsArtifact {
  factsVersion: string
  workerId: string
  workerVersion: string
  language: string
  nodes: NodeFact[]
  edges: EdgeFact[]
  httpCalls: HttpCallFact[]
  diagnostics: DiagnosticFact[]
  coverage: CoverageFact
}
