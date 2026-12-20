import { useMemo } from 'react'
import { EvidenceDrawer } from '../../components/EvidenceDrawer'
import { NodePanel } from '../../components/NodePanel'
import { defaultArchitectureQuery, parseArchitectureQuery } from '../../lib/architectureQuery'
import type { ArchitectureQuery } from '../../lib/architectureQuery'
import { architecturePath } from '../../lib/architectureQuery'
import { Link, useRouter } from '../../lib/router'
import { ExploreView } from './ExploreView'
import { ModuleMapView } from './ModuleMapView'
import { OverviewView } from './OverviewView'

function viewQuery(query: ArchitectureQuery, view: ArchitectureQuery['view']): ArchitectureQuery {
  if (view === 'overview') {
    return {
      ...defaultArchitectureQuery(),
      view: 'overview',
      node: query.node,
      evidence: query.evidence,
    }
  }
  if (view === 'module') {
    return {
      ...defaultArchitectureQuery(),
      view: 'module',
      module: query.module,
      expand: query.view === 'module' ? query.expand : null,
      node: query.node,
      evidence: query.evidence,
    }
  }
  return {
    ...defaultArchitectureQuery(),
    view: 'explore',
    node: query.node,
    evidence: query.evidence,
    direction: query.view === 'explore' ? query.direction : 'both',
    kind: query.view === 'explore' ? query.kind : null,
    limit: query.view === 'explore' ? query.limit : null,
  }
}

export function ArchitectureView({ runId }: { runId: string }) {
  const { search, navigate } = useRouter()
  const query = useMemo(() => parseArchitectureQuery(search), [search])
  const onNavigate = (patch: Partial<ArchitectureQuery>) => {
    navigate(architecturePath(runId, { ...query, ...patch }))
  }

  const views: Array<{ id: ArchitectureQuery['view']; label: string }> = [
    { id: 'overview', label: 'Visão geral' },
    { id: 'module', label: 'Mapa do módulo' },
    { id: 'explore', label: 'Exploração' },
  ]

  return (
    <>
      <nav className="subnav" aria-label="Visões da arquitetura">
        {views.map((view) => (
          <Link
            key={view.id}
            to={architecturePath(runId, viewQuery(query, view.id))}
            className={view.id === query.view ? 'subnav__link subnav__link--active' : 'subnav__link'}
            aria-current={view.id === query.view ? 'page' : undefined}
          >
            {view.label}
          </Link>
        ))}
      </nav>

      <div
        className={
          query.node || query.evidence
            ? 'architecture-workspace architecture-workspace--with-panel'
            : 'architecture-workspace'
        }
      >
        <div className="architecture-main">
          {query.view === 'overview' ? (
            <OverviewView runId={runId} query={query} onNavigate={onNavigate} />
          ) : null}
          {query.view === 'module' ? (
            <ModuleMapView runId={runId} query={query} onNavigate={onNavigate} />
          ) : null}
          {query.view === 'explore' ? (
            <ExploreView runId={runId} query={query} onNavigate={onNavigate} />
          ) : null}
        </div>

        {query.node || query.evidence ? (
          <div className="architecture-side">
            {query.node ? (
              <NodePanel
                runId={runId}
                nodeKey={query.node}
                showExplore={query.view !== 'explore'}
                onClose={() => onNavigate({ node: null, evidence: null })}
                onOpenEvidence={(evidenceId) => onNavigate({ evidence: evidenceId })}
                onExplore={(nodeKey) =>
                  onNavigate({
                    view: 'explore',
                    node: nodeKey,
                    module: null,
                    expand: null,
                    evidence: null,
                  })
                }
              />
            ) : null}
            {query.evidence ? (
              <EvidenceDrawer
                runId={runId}
                evidenceId={query.evidence}
                onClose={() => onNavigate({ evidence: null })}
              />
            ) : null}
          </div>
        ) : null}
      </div>
    </>
  )
}
