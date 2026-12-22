interface FindingsBadgeNoticeProps {
  error: unknown
  onRetry: () => void
}

export function FindingsBadgeNotice({ error, onRetry }: FindingsBadgeNoticeProps) {
  if (!error) return null
  return (
    <p className="notice" role="status">
      Não foi possível carregar os achados para badges.{' '}
      <button type="button" className="button button--ghost" onClick={onRetry}>
        Tentar novamente
      </button>
    </p>
  )
}
