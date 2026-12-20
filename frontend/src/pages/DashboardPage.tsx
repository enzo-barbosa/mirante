import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from '../api/client'
import type { AccountLimits, Project } from '../api/client'
import { EmptyState, ErrorBanner, LoadingState } from '../components/Feedback'
import { Link } from '../lib/router'
import { formatBytes, formatDateTime } from '../lib/format'

export function DashboardPage() {
  const [projects, setProjects] = useState<Project[]>([])
  const [limits, setLimits] = useState<AccountLimits | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [actionError, setActionError] = useState<unknown>(null)
  const [name, setName] = useState('')
  const [creating, setCreating] = useState(false)
  const [deletingId, setDeletingId] = useState<string | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      const [projectList, currentLimits] = await Promise.all([
        api.listProjects(),
        api.accountLimits(),
      ])
      setProjects(projectList.items)
      setLimits(currentLimits)
    } catch (err) {
      setError(err)
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  const createProject = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setCreating(true)
    setActionError(null)
    try {
      await api.createProject(name)
      setName('')
      await load()
    } catch (err) {
      setActionError(err)
    } finally {
      setCreating(false)
    }
  }

  const deleteProject = async (projectId: string) => {
    setDeletingId(projectId)
    setActionError(null)
    try {
      await api.deleteProject(projectId)
      await load()
    } catch (err) {
      setActionError(err)
    } finally {
      setDeletingId(null)
    }
  }

  return (
    <>
      <div className="page-heading">
        <div>
          <p className="eyebrow">Visão do usuário</p>
          <h1>Projetos</h1>
        </div>
        <Link to="/" className="button button--ghost" aria-label="Atualizar projetos">
          Atualizar
        </Link>
      </div>

      {loading ? <LoadingState label="Carregando projetos e quotas…" /> : null}
      {error ? <ErrorBanner error={error} onRetry={() => void load()} /> : null}

      {limits ? (
        <section className="panel" aria-labelledby="limits-title">
          <h2 id="limits-title">Quotas e uso atuais</h2>
          <dl className="quota-grid">
            <div>
              <dt>Análises ativas</dt>
              <dd>
                {limits.activeRuns} / {limits.maxActiveRunsPerUser}
              </dd>
            </div>
            <div>
              <dt>Fila global</dt>
              <dd>
                {limits.queuedRuns} / {limits.maxQueueSize}
              </dd>
            </div>
            <div>
              <dt>Armazenamento</dt>
              <dd>
                {formatBytes(limits.storageUsedBytes)} /{' '}
                {formatBytes(limits.maxStorageBytesPerUser)}
              </dd>
            </div>
            <div>
              <dt>Projetos</dt>
              <dd>
                {limits.projects} / {limits.maxProjects}
              </dd>
            </div>
          </dl>
        </section>
      ) : null}

      {actionError ? <ErrorBanner error={actionError} /> : null}

      <section className="panel" aria-labelledby="create-title">
        <h2 id="create-title">Novo projeto</h2>
        <form className="inline-form" onSubmit={createProject}>
          <label className="field">
            <span>Nome do projeto</span>
            <input
              type="text"
              value={name}
              onChange={(event) => setName(event.target.value)}
              maxLength={80}
              required
              placeholder="Ex.: Editalux"
            />
          </label>
          <button type="submit" className="button button--primary" disabled={creating}>
            {creating ? 'Criando…' : 'Criar projeto'}
          </button>
        </form>
      </section>

      <section aria-labelledby="projects-title">
        <h2 id="projects-title">Seus projetos</h2>
        {!loading && !error && projects.length === 0 ? (
          <EmptyState>Nenhum projeto ainda. Crie um projeto para enviar uma análise.</EmptyState>
        ) : null}
        {projects.length > 0 ? (
          <ul className="card-list">
            {projects.map((project) => (
              <li key={project.id} className="card">
                <div className="card__body">
                  <h3>
                    <Link to={`/projects/${encodeURIComponent(project.id)}`}>
                      {project.name}
                    </Link>
                  </h3>
                  <p className="muted">Criado em {formatDateTime(project.createdAt)}</p>
                </div>
                <div className="card__actions">
                  <Link
                    to={`/projects/${encodeURIComponent(project.id)}`}
                    className="button button--secondary"
                  >
                    Abrir projeto
                  </Link>
                  <button
                    type="button"
                    className="button button--danger"
                    onClick={() => void deleteProject(project.id)}
                    disabled={deletingId === project.id}
                  >
                    {deletingId === project.id ? 'Excluindo…' : 'Excluir'}
                  </button>
                </div>
              </li>
            ))}
          </ul>
        ) : null}
      </section>
    </>
  )
}
