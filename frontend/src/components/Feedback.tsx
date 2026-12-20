import { ApiError } from '../api/client'

export function errorDetails(error: unknown): { code: string; message: string } {
  if (error instanceof ApiError) {
    return { code: error.code, message: error.message }
  }
  return { code: 'REQUEST_FAILED', message: 'Não foi possível concluir a solicitação' }
}

export function ErrorBanner({
  error,
  onRetry,
}: {
  error: unknown
  onRetry?: () => void
}) {
  const details = errorDetails(error)
  return (
    <div className="error-banner" role="alert">
      <p>
        <strong>{details.message}</strong>
        {details.code ? <span className="error-banner__code"> ({details.code})</span> : null}
      </p>
      {onRetry ? (
        <button type="button" className="button button--secondary" onClick={onRetry}>
          Tentar novamente
        </button>
      ) : null}
    </div>
  )
}

export function LoadingState({ label = 'Carregando…' }: { label?: string }) {
  return (
    <p className="state state--loading" role="status">
      {label}
    </p>
  )
}

export function EmptyState({ children }: { children: string }) {
  return <p className="state state--empty">{children}</p>
}
