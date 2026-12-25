import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { Snippet } from '../api/client'
import { ErrorBanner, LoadingState } from './Feedback'

interface EvidenceDrawerProps {
  runId: string
  evidenceId: string
  onClose: () => void
}

export function EvidenceDrawer({ runId, evidenceId, onClose }: EvidenceDrawerProps) {
  const [snippet, setSnippet] = useState<Snippet | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    setSnippet(null)
    api
      .snippet(runId, evidenceId, {}, controller.signal)
      .then((result) => {
        if (active) setSnippet(result)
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
  }, [runId, evidenceId, reloadToken])

  return (
    <aside className="side-panel evidence-drawer" aria-label="Gaveta de evidência">
      <div className="side-panel__header">
        <h2>Evidência</h2>
        <button type="button" className="button button--ghost" onClick={onClose}>
          Fechar evidência
        </button>
      </div>

      {loading ? <LoadingState label="Carregando trecho…" /> : null}
      {error ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}

      {snippet ? (
        <>
          <div className="evidence-drawer__meta">
            <p className="eyebrow">Arquivo do snapshot</p>
            <p className="evidence-item__path evidence-drawer__path">{snippet.path}</p>
            <p className="muted evidence-drawer__range">
              Span {snippet.startLine}:{snippet.startCol}–{snippet.endLine}:{snippet.endCol} ·
              linhas {snippet.fromLine}–{snippet.toLine}
            </p>
          </div>
          {snippet.truncated ? (
            <p className="notice" role="status">
              Trecho truncado no limite de linhas/texto; o arquivo completo permanece no snapshot.
            </p>
          ) : null}
          <pre
            className="snippet"
            aria-label={`Trecho de ${snippet.path}`}
            tabIndex={0}
          >
            {snippet.lines.map((line) => {
              const highlighted = line.line >= snippet.startLine && line.line <= snippet.endLine
              return (
                <span
                  key={line.line}
                  className={
                    highlighted
                      ? 'snippet__line snippet__line--highlight'
                      : 'snippet__line'
                  }
                  data-in-span={highlighted ? 'true' : 'false'}
                >
                  <span className="snippet__marker" aria-hidden="true">
                    {highlighted ? '▸' : ' '}
                  </span>
                  <span className="snippet__line-number" aria-hidden="true">
                    {line.line}
                  </span>
                  <span className="snippet__text">{line.text}</span>
                  {'\n'}
                </span>
              )
            })}
          </pre>
        </>
      ) : null}
    </aside>
  )
}
