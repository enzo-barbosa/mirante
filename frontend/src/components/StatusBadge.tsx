import { STATUS_LABELS } from '../lib/format'

export function StatusBadge({ status }: { status: string }) {
  return <span className={`badge badge--${status}`}>{STATUS_LABELS[status] ?? status}</span>
}
