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
    })
  } catch {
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
}
