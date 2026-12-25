import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import type { FormEvent, KeyboardEvent as ReactKeyboardEvent } from 'react'
import { api, ApiError } from '../api/client'
import type { NodeSummary, SearchResult } from '../api/client'
import { nodeKindLabel } from '../lib/graphModel'
import { ErrorBanner, LoadingState } from './Feedback'

interface SearchDialogProps {
  runId: string
  onSelect: (node: NodeSummary) => void
}

export function SearchDialog({ runId, onSelect }: SearchDialogProps) {
  const [open, setOpen] = useState(false)
  const [term, setTerm] = useState('')
  const [result, setResult] = useState<SearchResult | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const inputRef = useRef<HTMLInputElement | null>(null)
  const triggerRef = useRef<HTMLButtonElement | null>(null)
  const dialogRef = useRef<HTMLDivElement | null>(null)
  const wasOpenRef = useRef(false)
  const controllerRef = useRef<AbortController | null>(null)

  useLayoutEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        setOpen((value) => !value)
      } else if (event.key === 'Escape') {
        setOpen(false)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])

  useEffect(() => {
    if (open) {
      wasOpenRef.current = true
      inputRef.current?.focus()
      return
    }
    if (wasOpenRef.current) {
      wasOpenRef.current = false
      triggerRef.current?.focus()
    }
  }, [open])

  const trapTab = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.key !== 'Tab') return
    const container = dialogRef.current
    if (!container) return
    const focusables = Array.from(
      container.querySelectorAll<HTMLElement>(
        'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
      ),
    )
    if (focusables.length === 0) return
    const currentIndex = focusables.indexOf(document.activeElement as HTMLElement)
    let nextIndex: number
    if (currentIndex === -1) {
      nextIndex = event.shiftKey ? focusables.length - 1 : 0
    } else if (event.shiftKey) {
      nextIndex = (currentIndex - 1 + focusables.length) % focusables.length
    } else {
      nextIndex = (currentIndex + 1) % focusables.length
    }
    event.preventDefault()
    focusables[nextIndex]?.focus()
  }

  useEffect(
    () => () => {
      controllerRef.current?.abort()
    },
    [],
  )

  const runSearch = async (value: string) => {
    const trimmed = value.trim()
    if (trimmed.length < 2 || trimmed.length > 100) {
      setResult(null)
      setError(
        new ApiError(400, 'INVALID_PARAMETER', 'Informe um termo com 2 a 100 caracteres'),
      )
      return
    }
    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller
    setLoading(true)
    setError(null)
    try {
      const response = await api.search(runId, trimmed, { limit: 10 }, controller.signal)
      if (!controller.signal.aborted) setResult(response)
    } catch (err) {
      if (controller.signal.aborted) return
      setResult(null)
      setError(err)
    } finally {
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  const onSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    void runSearch(term)
  }

  const select = (node: NodeSummary) => {
    onSelect(node)
    setOpen(false)
  }

  return (
    <>
      <button
        ref={triggerRef}
        type="button"
        className="button button--secondary"
        onClick={() => setOpen(true)}
        aria-haspopup="dialog"
      >
        Buscar no modelo <span className="kbd">Ctrl+K</span>
      </button>

      {open ? (
        <div
          className="dialog-backdrop"
          onMouseDown={(event) => {
            if (event.target === event.currentTarget) setOpen(false)
          }}
        >
          <div
            ref={dialogRef}
            className="dialog"
            role="dialog"
            aria-modal="true"
            aria-labelledby="model-search-title"
            aria-describedby="model-search-hint"
            onKeyDown={trapTab}
          >
            <div className="dialog__header">
              <h2 id="model-search-title">Busca global no modelo</h2>
              <button
                type="button"
                className="button button--ghost"
                onClick={() => setOpen(false)}
              >
                Fechar busca
              </button>
            </div>
            <p id="model-search-hint" className="visually-hidden">
              Busque nós pelo nome, qualifiedName ou chave. Use Ctrl+K para abrir ou fechar e Esc
              para fechar.
            </p>
            <form className="inline-form" onSubmit={onSubmit}>
              <label className="field">
                <span>Termo de busca</span>
                <input
                  ref={inputRef}
                  value={term}
                  onChange={(event) => setTerm(event.target.value)}
                  placeholder="Nome, qualifiedName ou chave"
                />
              </label>
              <button type="submit" className="button button--primary" disabled={loading}>
                {loading ? 'Buscando…' : 'Buscar'}
              </button>
            </form>

            {error ? <ErrorBanner error={error} onRetry={() => void runSearch(term)} /> : null}
            {loading ? <LoadingState label="Buscando nós…" /> : null}
            {!loading && !error && !result ? (
              <p className="muted">
                Informe ao menos 2 caracteres. Use Ctrl+K para abrir ou fechar e Esc para fechar.
              </p>
            ) : null}
            {result ? (
              <div className="search-results">
                <p className="muted">
                  Resultados para “{result.q}” ({result.items.length}
                  {result.truncated ? ` de mais de ${result.limit}` : ''})
                </p>
                {result.truncated ? (
                  <p className="notice" role="status">
                    Busca truncada em {result.limit} resultados; refine o termo.
                  </p>
                ) : null}
                {result.items.length === 0 ? (
                  <p className="state state--empty">Nenhum nó encontrado.</p>
                ) : (
                  <ul className="search-result-list">
                    {result.items.map((node) => (
                      <li key={node.key}>
                        <button
                          type="button"
                          className="search-result"
                          onClick={() => select(node)}
                        >
                          <span className="search-result__name">{node.name}</span>
                          <span className="search-result__meta">
                            {nodeKindLabel(node.kind)}
                            {node.layer ? ` · ${node.layer}` : ''}
                          </span>
                          <span className="search-result__key">
                            {node.qualifiedName ?? node.key}
                          </span>
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            ) : null}
          </div>
        </div>
      ) : null}
    </>
  )
}
