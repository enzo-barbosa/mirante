export interface User {
  id: string
  email: string
  displayName: string | null
}

export interface Project {
  id: string
  name: string
  createdAt: string
}

export interface ProjectList {
  items: Project[]
}

export interface RunError {
  code: string
  message: string
}

export type RunStatusValue = 'queued' | 'running' | 'succeeded' | 'failed' | 'cancelled'

export interface ProjectRun {
  runId: string
  snapshotId: string
  sourceType: string
  sourceRef: string
  snapshotStatus: string
  status: RunStatusValue
  stage: string | null
  progress: number
  error: RunError | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  updatedAt: string
}

export interface ProjectDetail {
  id: string
  name: string
  createdAt: string
  runs: ProjectRun[]
}

export interface AccountLimits {
  projects: number
  maxProjects: number
  activeRuns: number
  maxActiveRunsPerUser: number
  queuedRuns: number
  maxQueueSize: number
  storageUsedBytes: number
  maxStorageBytesPerUser: number
}

export interface Submission {
  snapshotId: string
  runId: string
  status: string
}

export interface RunStatus {
  runId: string
  status: RunStatusValue
  stage: string | null
  progress: number
  error: RunError | null
  createdAt: string
  startedAt: string | null
  finishedAt: string | null
  updatedAt: string
}

export interface NodeSummary {
  key: string
  kind: string
  name: string
  qualifiedName: string | null
  layer: string | null
}

export interface Totals {
  nodes: number
  types: number
  functions: number
  endpoints: number
  tables: number
  externalServices: number
  unresolved: number
}

export interface ModuleOverview {
  key: string
  name: string
  qualifiedName: string | null
  totals: Totals
  byKind: Record<string, number>
  byLayer: Record<string, number>
}

export interface AggregatedEdge {
  fromKey: string
  toKey: string
  kind: string
  count: number
}

export interface Overview {
  modules: ModuleOverview[]
  totals: Totals
  byKind: Record<string, number>
  byLayer: Record<string, number>
  destinations: NodeSummary[]
  destinationsTruncated: boolean
  aggregatedEdges: AggregatedEdge[]
  aggregatedEdgesTruncated: boolean
}

export interface RunSummary {
  runId: string
  status: RunStatusValue
  stage: string | null
  progress: number
  versions: Record<string, unknown>
  summary: Record<string, unknown>
  coverage: { metrics: Record<string, number> }
}

export interface EvidenceView {
  id: string
  path: string
  startLine: number
  startCol: number
  endLine: number
  endCol: number
  sourceType: string
  producerType: string
  producerId: string
  producerVersion: string
  note: string | null
}

export interface NodeDetail extends NodeSummary {
  language: string | null
  moduleKey: string | null
  parentKey: string | null
  derivation: string
  confidence: string | null
  metadata: unknown
  evidence: EvidenceView[]
}

export interface EdgeView {
  key: string
  kind: string
  fromKey: string
  toKey: string
  discriminator: string | null
  derivation: string
  confidence: string | null
  heuristicId: string | null
  heuristicVersion: string | null
  attributes: Record<string, unknown>
  evidenceIds: string[]
}

export interface EdgeSummary {
  key: string
  kind: string
  fromKey: string
  toKey: string
  discriminator: string | null
  derivation: string
}

export interface NeighborItem {
  direction: string
  neighbor: NodeSummary
  edge: EdgeView
}

export interface Neighbors {
  nodeKey: string
  direction: string
  kind: string | null
  limit: number
  truncated: boolean
  items: NeighborItem[]
}

export interface ModuleTypeGroup {
  layer: string
  stereotype: string
  count: number
  truncated: boolean
  nodes: NodeSummary[]
}

export interface ExpandedFunctions {
  typeKey: string
  total: number
  truncated: boolean
  items: NodeSummary[]
}

export interface ModuleMap {
  module: NodeSummary
  groups: ModuleTypeGroup[]
  surrounding: NodeSummary[]
  surroundingTruncated: boolean
  expandedFunctions: ExpandedFunctions | null
  edges: EdgeSummary[]
  edgesTruncated: boolean
}

export interface SearchResult {
  q: string
  limit: number
  truncated: boolean
  items: NodeSummary[]
}

export interface FlowSummary {
  key: string
  entryNodeKey: string
  scope: string
  builderVersion: string
  truncated: boolean
  stepCount: number
  entryNode: NodeSummary
}

export interface Flows {
  total: number
  items: FlowSummary[]
}

export interface FlowEdgeSummary {
  key: string
  kind: string
  fromKey: string
  toKey: string
  discriminator: string | null
  derivation: string
  attributes: Record<string, unknown>
}

export interface FlowStepView {
  stepKey: string
  parentStepKey: string | null
  nodeKey: string
  viaEdgeKey: string | null
  depth: number
  branchIndex: number
  isPrimary: boolean
  cycleTargetStepKey: string | null
  node: NodeSummary
  viaEdge: FlowEdgeSummary | null
}

export interface FlowDetail {
  key: string
  entryNodeKey: string
  scope: string
  builderVersion: string
  truncated: boolean
  stepCount: number
  entryNode: NodeSummary
  steps: FlowStepView[]
}

export interface FindingAnchors {
  nodeKeys: string[]
  edgeKeys: string[]
  flowKeys: string[]
}

export interface FindingRecommendation {
  action: string
  expectedBenefit: string
  risks: string[]
}

export interface Finding {
  key: string
  ruleId: string
  ruleVersion: string
  category: string
  confidence: string
  title: string
  summary: string
  anchors: FindingAnchors
  evidenceIds: string[]
  assumptions: string[]
  verification: string[]
  recommendation: FindingRecommendation
  refutation: string[]
  inputs: Record<string, unknown>
}

export interface Findings {
  total: number
  items: Finding[]
}

export type AiTargetKind = 'module' | 'flow' | 'finding'

export interface AiStatus {
  enabled: boolean
  providerName: string
  consentRequired: boolean
  dailyRequestsUsed: number
  dailyRequestsLimit: number
  dailyTokensUsed: number
  dailyTokensLimit: number
  globalBudgetExhausted: boolean
}

export interface ExplanationCitation {
  evidenceId: string
  quote: string
}

export interface ExplanationClaim {
  text: string
  citations: ExplanationCitation[]
}

export interface ExplanationModel {
  provider: string
  modelId: string
}

export interface ExplanationManifest {
  runId: string
  kind: string
  targetKey: string | null
  contextVersion: string
  nodeKeys: string[]
  edgeKeys: string[]
  flowKeys: string[]
  findingKeys: string[]
  evidenceIds: string[]
  estimatedTokens: number
  tokenBudget: number
  truncated: boolean
  redactions: number
  omittedEvidence: number
}

export interface Explanation {
  schemaVersion: string
  kind: 'module' | 'flow' | 'finding' | 'question'
  targetKey: string | null
  status: 'answered' | 'insufficient_evidence'
  claims: ExplanationClaim[]
  gaps: string[]
  fallback: string | null
  model: ExplanationModel
  promptVersion: string
  contextManifest: ExplanationManifest
}

export interface SnippetLine {
  line: number
  text: string
}

export interface Snippet {
  evidenceId: string
  path: string
  startLine: number
  startCol: number
  endLine: number
  endCol: number
  contextLines: number
  maxLines: number
  fromLine: number
  toLine: number
  truncated: boolean
  lines: SnippetLine[]
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

export function readCookie(name: string): string | null {
  if (typeof document === 'undefined') return null
  const prefix = `${name}=`
  for (const part of document.cookie.split(';')) {
    const trimmed = part.trim()
    if (trimmed.startsWith(prefix)) {
      return decodeURIComponent(trimmed.slice(prefix.length))
    }
  }
  return null
}

interface RequestOptions {
  method?: string
  body?: unknown
  signal?: AbortSignal
}

async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const method = options.method ?? 'GET'
  const headers: Record<string, string> = { Accept: 'application/json' }
  let body: BodyInit | undefined
  if (options.body instanceof FormData) {
    body = options.body
  } else if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(options.body)
  }
  if (method !== 'GET' && method !== 'HEAD') {
    const csrf = readCookie('XSRF-TOKEN')
    if (csrf) headers['X-XSRF-TOKEN'] = csrf
  }
  let response: Response
  try {
    response = await fetch(path, {
      method,
      headers,
      body,
      credentials: 'same-origin',
      signal: options.signal,
    })
  } catch (err) {
    if (options.signal?.aborted) throw err
    throw new ApiError(0, 'NETWORK_ERROR', 'Não foi possível conectar ao servidor')
  }
  if (response.status === 401 && typeof window !== 'undefined') {
    window.dispatchEvent(new Event('mirante:unauthorized'))
  }
  if (response.status === 204) return undefined as T
  const text = await response.text()
  let data: unknown = null
  if (text) {
    try {
      data = JSON.parse(text)
    } catch {
      data = null
    }
  }
  if (!response.ok) {
    const envelope = data as { error?: { code?: string; message?: string } } | null
    throw new ApiError(
      response.status,
      envelope?.error?.code ?? 'HTTP_ERROR',
      envelope?.error?.message ?? 'Falha na requisição',
    )
  }
  return data as T
}

function withQuery(path: string, params: Record<string, string | number | null | undefined>): string {
  const search = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value === null || value === undefined || value === '') continue
    search.set(name, String(value))
  }
  const query = search.toString()
  return query ? `${path}?${query}` : path
}

export const api = {
  me: () => request<User>('/api/auth/me'),
  localLogin: (email: string, displayName: string) =>
    request<User>('/api/auth/local-login', {
      method: 'POST',
      body: { email, displayName: displayName.trim() || undefined },
    }),
  logout: () => request<void>('/api/auth/logout', { method: 'POST' }),
  listProjects: () => request<ProjectList>('/api/projects'),
  projectDetail: (projectId: string) =>
    request<ProjectDetail>(`/api/projects/${encodeURIComponent(projectId)}`),
  createProject: (name: string) =>
    request<Project>('/api/projects', { method: 'POST', body: { name } }),
  deleteProject: (projectId: string) =>
    request<void>(`/api/projects/${encodeURIComponent(projectId)}`, { method: 'DELETE' }),
  accountLimits: () => request<AccountLimits>('/api/account/limits'),
  uploadZip: (projectId: string, file: File) => {
    const form = new FormData()
    form.append('file', file)
    return request<Submission>(
      `/api/projects/${encodeURIComponent(projectId)}/snapshots/zip`,
      { method: 'POST', body: form },
    )
  },
  submitGithub: (projectId: string, url: string) =>
    request<Submission>(
      `/api/projects/${encodeURIComponent(projectId)}/snapshots/github`,
      { method: 'POST', body: { url } },
    ),
  runStatus: (runId: string) =>
    request<RunStatus>(`/api/runs/${encodeURIComponent(runId)}/status`),
  cancelRun: (runId: string) =>
    request<RunStatus>(`/api/runs/${encodeURIComponent(runId)}/cancel`, { method: 'POST' }),
  runSummary: (runId: string, signal?: AbortSignal) =>
    request<RunSummary>(`/api/runs/${encodeURIComponent(runId)}`, { signal }),
  overview: (runId: string, signal?: AbortSignal) =>
    request<Overview>(`/api/runs/${encodeURIComponent(runId)}/overview`, { signal }),
  moduleMap: (
    runId: string,
    key: string,
    options: { expand?: string | null; limit?: number } = {},
    signal?: AbortSignal,
  ) =>
    request<ModuleMap>(
      withQuery(`/api/runs/${encodeURIComponent(runId)}/module-map`, {
        key,
        expand: options.expand,
        limit: options.limit,
      }),
      { signal },
    ),
  node: (runId: string, key: string, signal?: AbortSignal) =>
    request<NodeDetail>(
      withQuery(`/api/runs/${encodeURIComponent(runId)}/node`, { key }),
      { signal },
    ),
  neighbors: (
    runId: string,
    key: string,
    options: { direction?: string | null; kind?: string | null; limit?: number } = {},
    signal?: AbortSignal,
  ) =>
    request<Neighbors>(
      withQuery(`/api/runs/${encodeURIComponent(runId)}/neighbors`, {
        key,
        direction: options.direction,
        kind: options.kind,
        limit: options.limit,
      }),
      { signal },
    ),
  search: (
    runId: string,
    q: string,
    options: { limit?: number } = {},
    signal?: AbortSignal,
  ) =>
    request<SearchResult>(
      withQuery(`/api/runs/${encodeURIComponent(runId)}/search`, {
        q,
        limit: options.limit,
      }),
      { signal },
    ),
  flows: (runId: string, signal?: AbortSignal) =>
    request<Flows>(`/api/runs/${encodeURIComponent(runId)}/flows`, { signal }),
  findings: (runId: string, signal?: AbortSignal) =>
    request<Findings>(`/api/runs/${encodeURIComponent(runId)}/findings`, { signal }),
  aiStatus: (runId: string, signal?: AbortSignal) =>
    request<AiStatus>(`/api/runs/${encodeURIComponent(runId)}/ai/status`, { signal }),
  explain: (
    runId: string,
    kind: AiTargetKind,
    targetKey: string,
    signal?: AbortSignal,
  ) =>
    request<Explanation>(`/api/runs/${encodeURIComponent(runId)}/explanations`, {
      method: 'POST',
      body: { kind, targetKey, consent: true },
      signal,
    }),
  ask: (runId: string, question: string, signal?: AbortSignal) =>
    request<Explanation>(`/api/runs/${encodeURIComponent(runId)}/questions`, {
      method: 'POST',
      body: { question, consent: true },
      signal,
    }),
  flowDetail: (runId: string, key: string, signal?: AbortSignal) =>
    request<FlowDetail>(
      withQuery(`/api/runs/${encodeURIComponent(runId)}/flows/detail`, { key }),
      { signal },
    ),
  snippet: (
    runId: string,
    evidenceId: string,
    options: { contextLines?: number; maxLines?: number } = {},
    signal?: AbortSignal,
  ) =>
    request<Snippet>(
      withQuery(
        `/api/runs/${encodeURIComponent(runId)}/evidence/${encodeURIComponent(evidenceId)}/snippet`,
        { contextLines: options.contextLines, maxLines: options.maxLines },
      ),
      { signal },
    ),
}
