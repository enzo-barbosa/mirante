import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { NodeDetail } from '../api/client'
import { derivationLabel } from '../lib/format'
import { nodeKindLabel } from '../lib/graphModel'
import { ErrorBanner, LoadingState } from './Feedback'

interface NodePanelProps {
  runId: string
  nodeKey: string
  showExplore: boolean
  onClose: () => void
  onOpenEvidence: (evidenceId: string) => void
  onExplore: (nodeKey: string) => void
}

export function NodePanel({
  runId,
  nodeKey,
  showExplore,
  onClose,
  onOpenEvidence,
  onExplore,
}: NodePanelProps) {
  const [node, setNode] = useState<NodeDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    setNode(null)
    api
      .node(runId, nodeKey, controller.signal)
      .then((result) => {
        if (active) setNode(result)
      })
      .catch((err: unknown) => {
        if (!active || controller.signal.aborted) return
        setError(err)
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [runId, nodeKey, reloadToken])

  return (
    <aside className="side-panel" aria-label="Painel do nó">
      <div className="side-panel__header">
        <h2>Painel do nó</h2>
        <button type="button" className="button button--ghost" onClick={onClose}>
          Fechar painel
        </button>
      </div>

      {loading ? <LoadingState label="Carregando nó…" /> : null}
      {error ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}

      {node ? (
        <>
          <div className="node-panel__heading">
            <span className="badge">{nodeKindLabel(node.kind)}</span>
            <h3>{node.name}</h3>
          </div>
          <p className="code-inline">{node.key}</p>
          {node.qualifiedName ? <p className="muted">{node.qualifiedName}</p> : null}

          <dl className="detail-grid">
            <div>
              <dt>Linguagem</dt>
              <dd>{node.language ?? '—'}</dd>
            </div>
            <div>
              <dt>Camada</dt>
              <dd>{node.layer ?? '—'}</dd>
            </div>
            <div>
              <dt>Módulo</dt>
              <dd>{node.moduleKey ?? '—'}</dd>
            </div>
            <div>
              <dt>Pai</dt>
              <dd>{node.parentKey ?? '—'}</dd>
            </div>
            <div>
              <dt>Derivação</dt>
              <dd>{derivationLabel(node.derivation)}</dd>
            </div>
            <div>
              <dt>Confiança</dt>
              <dd>{node.confidence ?? '—'}</dd>
            </div>
          </dl>

          <h4>Metadados</h4>
          <pre className="code-block">{JSON.stringify(node.metadata ?? {}, null, 2)}</pre>

          <h4>Evidências ({node.evidence.length})</h4>
          {node.evidence.length === 0 ? (
            <p className="muted">Nenhuma evidência registrada.</p>
          ) : (
            <ul className="evidence-list">
              {node.evidence.map((evidence) => (
                <li key={evidence.id} className="evidence-item">
                  <div>
                    <p className="evidence-item__path">{evidence.path}</p>
                    <p className="muted">
                      Linhas {evidence.startLine}–{evidence.endLine} · {evidence.sourceType} ·{' '}
                      {evidence.producerType}/{evidence.producerId}@{evidence.producerVersion}
                    </p>
                    {evidence.note ? <p className="muted">{evidence.note}</p> : null}
                  </div>
                  <button
                    type="button"
                    className="button button--secondary"
                    aria-label={`Ver trecho de ${evidence.path} (linhas ${evidence.startLine}–${evidence.endLine})`}
                    onClick={() => onOpenEvidence(evidence.id)}
                  >
                    Ver trecho
                  </button>
                </li>
              ))}
            </ul>
          )}

          {showExplore ? (
            <button
              type="button"
              className="button button--primary"
              onClick={() => onExplore(node.key)}
            >
              Explorar vizinhança
            </button>
          ) : null}
        </>
      ) : null}
    </aside>
  )
}
