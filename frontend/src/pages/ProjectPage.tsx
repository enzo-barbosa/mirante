import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from '../api/client'
import type { ProjectDetail } from '../api/client'
import { EmptyState, ErrorBanner, LoadingState } from '../components/Feedback'
import { StatusBadge } from '../components/StatusBadge'
import { formatDateTime } from '../lib/format'
import { Link, runPath, useRouter } from '../lib/router'

export function ProjectPage({ projectId }: { projectId: string }) {
  const { navigate } = useRouter()
  const [detail, setDetail] = useState<ProjectDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [zipFile, setZipFile] = useState<File | null>(null)
  const [githubUrl, setGithubUrl] = useState('')
  const [submitting, setSubmitting] = useState<'zip' | 'github' | null>(null)
  const [submitError, setSubmitError] = useState<unknown>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      setDetail(await api.projectDetail(projectId))
    } catch (err) {
      setError(err)
    } finally {
      setLoading(false)
    }
  }, [projectId])

  useEffect(() => {
    void load()
  }, [load])

  const submitZip = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!zipFile) return
    setSubmitting('zip')
    setSubmitError(null)
    try {
      const submission = await api.uploadZip(projectId, zipFile)
      navigate(runPath(submission.runId))
    } catch (err) {
      setSubmitError(err)
    } finally {
      setSubmitting(null)
    }
  }

  const submitGithub = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setSubmitting('github')
    setSubmitError(null)
    try {
      const submission = await api.submitGithub(projectId, githubUrl)
      navigate(runPath(submission.runId))
    } catch (err) {
      setSubmitError(err)
    } finally {
      setSubmitting(null)
    }
  }

  return (
    <>
      <p className="breadcrumb">
        <Link to="/">Projetos</Link> / {detail?.name ?? 'Projeto'}
      </p>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Projeto</p>
          <h1>{detail?.name ?? 'Carregando projeto…'}</h1>
          {detail ? (
            <p className="muted">Criado em {formatDateTime(detail.createdAt)}</p>
          ) : null}
        </div>
        <Link to="/" className="button button--ghost">
          Voltar ao dashboard
        </Link>
      </div>

      {loading ? <LoadingState label="Carregando análises do projeto…" /> : null}
      {error ? <ErrorBanner error={error} onRetry={() => void load()} /> : null}

      {detail ? (
        <>
          <section className="panel" aria-labelledby="submission-title">
            <h2 id="submission-title">Nova análise</h2>
            {submitError ? <ErrorBanner error={submitError} /> : null}
            <div className="submission-grid">
              <form className="form" onSubmit={submitZip}>
                <h3>Enviar ZIP</h3>
                <label className="field">
                  <span>Arquivo ZIP (≤ 10 MiB)</span>
                  <input
                    type="file"
                    accept=".zip,application/zip"
                    onChange={(event) => setZipFile(event.target.files?.[0] ?? null)}
                    required
                  />
                </label>
                <button
                  type="submit"
                  className="button button--primary"
                  disabled={submitting !== null || !zipFile}
                >
                  {submitting === 'zip' ? 'Enviando ZIP…' : 'Enviar ZIP'}
                </button>
              </form>
              <form className="form" onSubmit={submitGithub}>
                <h3>Repositório público do GitHub</h3>
                <label className="field">
                  <span>URL do repositório</span>
                  <input
                    type="url"
                    value={githubUrl}
                    onChange={(event) => setGithubUrl(event.target.value)}
                    placeholder="https://github.com/dono/repositorio"
                    required
                  />
                </label>
                <button
                  type="submit"
                  className="button button--primary"
                  disabled={submitting !== null || !githubUrl.trim()}
                >
                  {submitting === 'github' ? 'Enviando URL…' : 'Analisar GitHub'}
                </button>
              </form>
            </div>
          </section>

          <section aria-labelledby="runs-title">
            <h2 id="runs-title">Análises e snapshots</h2>
            {detail.runs.length === 0 ? (
              <EmptyState>Nenhuma análise ainda. Envie um ZIP ou URL pública do GitHub.</EmptyState>
            ) : (
              <ul className="card-list">
                {detail.runs.map((run) => (
                  <li key={run.runId} className="card">
                    <div className="card__body">
                      <div className="card__title-row">
                        <h3>{run.sourceRef}</h3>
                        <StatusBadge status={run.status} />
                      </div>
                      <p className="muted">
                        {run.sourceType === 'github' ? 'GitHub' : 'ZIP'} · snapshot{' '}
                        {run.snapshotStatus} · criado em {formatDateTime(run.createdAt)}
                      </p>
                      <p className="muted">
                        Estágio: {run.stage ?? '—'} · progresso {run.progress}% · atualizado em{' '}
                        {formatDateTime(run.updatedAt)}
                      </p>
                      {run.error ? (
                        <p className="run-error" role="alert">
                          <strong>{run.error.message}</strong> ({run.error.code})
                        </p>
                      ) : null}
                    </div>
                    <div className="card__actions">
                      <Link
                        to={runPath(run.runId, 'architecture')}
                        className="button button--secondary"
                      >
                        Acompanhar análise
                      </Link>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </>
      ) : null}
    </>
  )
}
