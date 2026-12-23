import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from '../api/client'
import type { AccountLimits, Project } from '../api/client'
import { ConfirmDialog } from '../components/ConfirmDialog'
import { EmptyState, ErrorBanner, LoadingState } from '../components/Feedback'
import { Link } from '../lib/router'
import { formatBytes, formatDateTime } from '../lib/format'

function quotaPercent(used: number, max: number): number {
  if (max <= 0) return 0
  return Math.min(100, Math.max(0, (used / max) * 100))
}

function QuotaCard({
  label,
  value,
  percent,
}: {
  label: string
  value: string
  percent: number
}) {
  return (
    <div className="quota-card">
      <dt>{label}</dt>
      <dd>{value}</dd>
      <div
        className="quota-card__bar"
        role="progressbar"
        aria-label={`Uso de ${label.toLowerCase()}`}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={Math.round(percent)}
      >
        <span style={{ width: `${percent}%` }} />
      </div>
    </div>
  )
}

export function DashboardPage() {
  const [projects, setProjects] = useState<Project[]>([])
  const [limits, setLimits] = useState<AccountLimits | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [actionError, setActionError] = useState<unknown>(null)
  const [name, setName] = useState('')
  const [creating, setCreating] = useState(false)
  const [deletingId, setDeletingId] = useState<string | null>(null)
  const [pendingDelete, setPendingDelete] = useState<Project | null>(null)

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

  const confirmDeleteProject = async () => {
    if (!pendingDelete) return
    const projectId = pendingDelete.id
    setDeletingId(projectId)
    setActionError(null)
    try {
      await api.deleteProject(projectId)
      setPendingDelete(null)
      await load()
    } catch (err) {
      setActionError(err)
      setPendingDelete(null)
    } finally {
      setDeletingId(null)
    }
  }

  return (
    <>
      <div className="page-heading page-heading--hero">
        <div>
          <p className="eyebrow">Painel</p>
          <h1>Projetos</h1>
          <p className="page-heading__lead">
            Organize seus repositórios, envie snapshots e acompanhe cada análise arquitetural.
          </p>
        </div>
        <button
          type="button"
          className="button button--ghost"
          onClick={() => void load()}
          disabled={loading}
        >
          Atualizar
        </button>
      </div>

      {loading ? <LoadingState label="Carregando projetos e quotas…" /> : null}
      {error ? <ErrorBanner error={error} onRetry={() => void load()} /> : null}

      {limits ? (
        <section className="panel panel--flush" aria-labelledby="limits-title">
          <div className="section-heading">
            <div>
              <p className="eyebrow">Limites da conta</p>
              <h2 id="limits-title">Quotas e uso atuais</h2>
            </div>
          </div>
          <dl className="quota-grid">
            <QuotaCard
              label="Análises ativas"
              value={`${limits.activeRuns} / ${limits.maxActiveRunsPerUser}`}
              percent={quotaPercent(limits.activeRuns, limits.maxActiveRunsPerUser)}
            />
            <QuotaCard
              label="Fila global"
              value={`${limits.queuedRuns} / ${limits.maxQueueSize}`}
              percent={quotaPercent(limits.queuedRuns, limits.maxQueueSize)}
            />
            <QuotaCard
              label="Armazenamento"
              value={`${formatBytes(limits.storageUsedBytes)} / ${formatBytes(
                limits.maxStorageBytesPerUser,
              )}`}
              percent={quotaPercent(limits.storageUsedBytes, limits.maxStorageBytesPerUser)}
            />
            <QuotaCard
              label="Projetos"
              value={`${limits.projects} / ${limits.maxProjects}`}
              percent={quotaPercent(limits.projects, limits.maxProjects)}
            />
          </dl>
        </section>
      ) : null}

      {actionError ? <ErrorBanner error={actionError} /> : null}

      <section className="panel panel--accent" aria-labelledby="create-title">
        <div className="create-panel">
          <div>
            <p className="eyebrow">Começar</p>
            <h2 id="create-title">Novo projeto</h2>
            <p className="muted">
              Crie um espaço para agrupar snapshots e análises de um mesmo sistema.
            </p>
          </div>
          <form className="inline-form create-panel__form" onSubmit={createProject}>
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
        </div>
      </section>

      <section aria-labelledby="projects-title">
        <div className="section-heading">
          <div>
            <p className="eyebrow">Portfólio</p>
            <h2 id="projects-title">Seus projetos</h2>
          </div>
          {projects.length > 0 ? (
            <span className="count-pill" aria-label={`${projects.length} projetos`}>
              {projects.length}
            </span>
          ) : null}
        </div>
        {!loading && !error && projects.length === 0 ? (
          <EmptyState>Nenhum projeto ainda. Crie um projeto para enviar uma análise.</EmptyState>
        ) : null}
        {projects.length > 0 ? (
          <ul className="card-list">
            {projects.map((project) => (
              <li key={project.id} className="card card--project">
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
                    className="button button--danger-ghost"
                    onClick={() => setPendingDelete(project)}
                    disabled={deletingId === project.id}
                  >
                    Excluir
                  </button>
                </div>
              </li>
            ))}
          </ul>
        ) : null}
      </section>

      <ConfirmDialog
        open={pendingDelete !== null}
        title="Excluir projeto"
        description={
          pendingDelete ? (
            <p>
              Excluir <strong>{pendingDelete.name}</strong> remove o projeto e todas as análises,
              snapshots e artefatos associados. Esta ação não pode ser desfeita.
            </p>
          ) : null
        }
        confirmLabel="Confirmar exclusão"
        busyLabel="Excluindo…"
        busy={pendingDelete !== null && deletingId === pendingDelete.id}
        onConfirm={() => void confirmDeleteProject()}
        onCancel={() => setPendingDelete(null)}
      />
    </>
  )
}
