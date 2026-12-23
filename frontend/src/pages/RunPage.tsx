import { useEffect, useState } from 'react'
import { api, ApiError } from '../api/client'
import type { NodeSummary, RunStatus } from '../api/client'
import { ErrorBanner, LoadingState } from '../components/Feedback'
import { SearchDialog } from '../components/SearchDialog'
import { StatusBadge } from '../components/StatusBadge'
import {
  architecturePath,
  defaultArchitectureQuery,
  parseArchitectureQuery,
} from '../lib/architectureQuery'
import { formatDateTime } from '../lib/format'
import { Link, runPath, useRouter } from '../lib/router'
import type { RunSection } from '../lib/router'
import { ArchitectureView } from './architecture/ArchitectureView'
import { AiView } from './ai/AiView'
import { FlowsView } from './flows/FlowsView'
import { FindingsView } from './findings/FindingsView'

const STAGE_LABELS: Record<string, string> = {
  queued: 'Na fila',
  ingesting: 'Ingerindo snapshot',
  parsing: 'Extraindo fatos',
  correlating: 'Correlacionando modelo',
  applying_rules: 'Aplicando regras',
  publishing: 'Publicando',
  published: 'Publicado',
  failed: 'Falhou',
  cancelled: 'Cancelada',
}

const SECTION_TITLES: Record<RunSection, string> = {
  architecture: 'Arquitetura',
  flows: 'Fluxos',
  findings: 'Achados',
  ai: 'IA',
}

export function RunPage({ runId, section }: { runId: string; section: RunSection }) {
  const { search, navigate } = useRouter()
  const [status, setStatus] = useState<RunStatus | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const [actionError, setActionError] = useState<unknown>(null)
  const [cancelling, setCancelling] = useState(false)
  const [cancelRequested, setCancelRequested] = useState(false)

  useEffect(() => {
    let cancelled = false
    let timer: number | undefined
    const poll = async () => {
      try {
        const next = await api.runStatus(runId)
        if (cancelled) return
        setStatus(next)
        setError(null)
        setLoading(false)
        if (next.status === 'queued' || next.status === 'running') {
          timer = window.setTimeout(() => void poll(), 1500)
        }
      } catch (err) {
        if (cancelled) return
        setError(err)
        setLoading(false)
      }
    }
    void poll()
    return () => {
      cancelled = true
      if (timer) window.clearTimeout(timer)
    }
  }, [runId, reloadToken])

  const cancel = async () => {
    setCancelling(true)
    setActionError(null)
    try {
      const next = await api.cancelRun(runId)
      setStatus(next)
      setCancelRequested(next.status === 'running')
    } catch (err) {
      setActionError(err)
      if (err instanceof ApiError) {
        setReloadToken((value) => value + 1)
      }
    } finally {
      setCancelling(false)
    }
  }

  const onSearchSelect = (node: NodeSummary) => {
    if (node.kind === 'module') {
      navigate(
        architecturePath(runId, {
          ...defaultArchitectureQuery(),
          view: 'module',
          module: node.key,
        }),
      )
      return
    }
    const current = parseArchitectureQuery(search)
    const base = current.view === 'explore' ? current : defaultArchitectureQuery()
    navigate(
      architecturePath(runId, {
        ...base,
        view: 'explore',
        node: node.key,
        module: null,
        expand: null,
        evidence: null,
      }),
    )
  }

  if (loading && !status) {
    return <LoadingState label="Carregando análise…" />
  }

  if (error && !status) {
    return (
      <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
    )
  }

  return (
    <>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Análise</p>
          <h1>Análise {runId.slice(0, 8)}</h1>
        </div>
        <div className="card__actions">
          {status?.status === 'succeeded' ? (
            <SearchDialog runId={runId} onSelect={onSearchSelect} />
          ) : null}
          <Link to="/" className="button button--ghost">
            Projetos
          </Link>
        </div>
      </div>

      {status ? (
        <section className="panel" aria-labelledby="run-status-title">
          <div className="run-summary">
            <h2 id="run-status-title" className="visually-hidden">
              Status da análise
            </h2>
            <div>
              <StatusBadge status={status.status} />
              <p className="run-stage">
                Estágio: <strong>{STAGE_LABELS[status.stage ?? ''] ?? status.stage ?? '—'}</strong>
              </p>
            </div>
            {status.status === 'queued' || status.status === 'running' ? (
              <button
                type="button"
                className="button button--danger"
                onClick={() => void cancel()}
                disabled={cancelling || cancelRequested}
              >
                {cancelling || cancelRequested ? 'Cancelando…' : 'Cancelar análise'}
              </button>
            ) : null}
          </div>
          <div
            className="progress"
            role="progressbar"
            aria-label="Progresso da análise"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={status.progress}
          >
            <div className="progress__bar" style={{ width: `${status.progress}%` }} />
          </div>
          <p className="muted">{status.progress}% concluído</p>
          {cancelRequested && status.status === 'running' ? (
            <p className="notice" role="status">
              Cancelamento solicitado; aguardando o worker encerrar.
            </p>
          ) : null}
          {status.error ? (
            <p className="run-error" role="alert">
              <strong>{status.error.message}</strong> ({status.error.code})
            </p>
          ) : null}
          <p className="muted">
            Criada em {formatDateTime(status.createdAt)}
            {status.finishedAt ? ` · finalizada em ${formatDateTime(status.finishedAt)}` : ''}
          </p>
        </section>
      ) : null}

      {actionError ? <ErrorBanner error={actionError} /> : null}
      {error && status ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}

      <nav className="tabs" aria-label="Seções da análise">
        {(['architecture', 'flows', 'findings', 'ai'] as RunSection[]).map((item) => (
          <Link
            key={item}
            to={runPath(runId, item)}
            className={item === section ? 'tab tab--active' : 'tab'}
            aria-current={item === section ? 'page' : undefined}
          >
            {SECTION_TITLES[item]}
          </Link>
        ))}
      </nav>

      {section === 'architecture' ? (
        status?.status === 'succeeded' ? (
          <ArchitectureView runId={runId} />
        ) : (
          <section className="panel" aria-label={SECTION_TITLES[section]}>
            <h2>{SECTION_TITLES[section]}</h2>
            <p className="muted">
              A visão arquitetural ficará disponível quando a análise concluir.
            </p>
          </section>
        )
      ) : null}
      {section === 'flows' ? (
        status?.status === 'succeeded' ? (
          <FlowsView runId={runId} />
        ) : (
          <section className="panel" aria-label={SECTION_TITLES[section]}>
            <h2>{SECTION_TITLES[section]}</h2>
            <p className="muted">Os fluxos ficarão disponíveis quando a análise concluir.</p>
          </section>
        )
      ) : null}
      {section === 'findings' ? (
        status?.status === 'succeeded' ? (
          <FindingsView runId={runId} />
        ) : (
          <section className="panel" aria-label={SECTION_TITLES[section]}>
            <h2>{SECTION_TITLES[section]}</h2>
            <p className="muted">
              Os achados ficarão disponíveis quando a análise concluir.
            </p>
          </section>
        )
      ) : null}
      {section === 'ai' ? (
        status?.status === 'succeeded' ? (
          <AiView runId={runId} />
        ) : (
          <section className="panel" aria-label={SECTION_TITLES[section]}>
            <h2>{SECTION_TITLES[section]}</h2>
            <p className="muted">
              As explicações e perguntas com IA ficarão disponíveis quando a análise concluir.
            </p>
          </section>
        )
      ) : null}
    </>
  )
}
