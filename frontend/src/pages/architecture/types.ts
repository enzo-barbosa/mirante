import type { ArchitectureQuery } from '../../lib/architectureQuery'

export interface ArchitectureViewProps {
  runId: string
  query: ArchitectureQuery
  onNavigate: (patch: Partial<ArchitectureQuery>) => void
}
