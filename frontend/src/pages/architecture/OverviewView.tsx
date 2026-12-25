import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import type { Overview, RunSummary } from '../../api/client'
import { EmptyState, ErrorBanner, LoadingState } from '../../components/Feedback'
import { FindingsBadgeNotice } from '../../components/FindingsBadgeNotice'
import { GraphCanvas } from '../../components/GraphCanvas'
import { findingBadgeForNode, indexFindings } from '../../lib/findingsModel'
import type { GraphEdgeInput } from '../../lib/graphModel'
import {
  edgeKindLabel,
  edgeLabel,
  edgeTone,
  graphNodeFromSummary,
  nodeKindLabel,
} from '../../lib/graphModel'
import { useFindings } from '../../lib/useFindings'
import type { ArchitectureViewProps } from './types'

const COVERAGE_HIGHLIGHTS: Array<[string, string]> = [
  ['model.nodes', 'Nós'],
  ['model.edges', 'Relações'],
  ['model.edges.http_calls', 'Chamadas HTTP'],
  ['model.edges.renders', 'Relações de renderização'],
  ['model.flows', 'Fluxos'],
  ['model.flow_steps', 'Passos de fluxo'],
  ['model.evidence', 'Evidências'],
  ['model.unresolved_nodes', 'Nós não resolvidos'],
  ['worker.java.call_sites', 'Chamadas (Java)'],
  ['worker.java.calls_resolved', 'Chamadas resolvidas'],
  ['worker.java.calls_inferred', 'Chamadas inferidas'],
  ['worker.java.calls_unresolved', 'Chamadas não resolvidas'],
  ['worker.java.external_calls', 'Chamadas externas'],
  ['worker.typescript.ui_components', 'Componentes de UI'],
  ['worker.typescript.hooks', 'Hooks'],
  ['worker.typescript.renders', 'Renderizações (TS)'],
  ['worker.typescript.http_calls', 'Chamadas HTTP (TS)'],
  ['correlation.http_calls_linked', 'Chamadas HTTP vinculadas'],
  ['correlation.http_calls_ambiguous', 'Chamadas HTTP ambíguas'],
  ['correlation.http_calls_unlinked', 'Chamadas HTTP não vinculadas'],
  ['correlation.interface_dispatch_edges', 'Dispatch por interface'],
  ['model.findings', 'Achados'],
]

function CoverageCard({ summary }: { summary: RunSummary }) {
  const metrics = summary.coverage.metrics
  const highlighted = COVERAGE_HIGHLIGHTS.filter(([key]) => key in metrics)
  const highlightedKeys = new Set(highlighted.map(([key]) => key))
  const others = Object.entries(metrics)
    .filter(([key]) => !highlightedKeys.has(key))
    .sort(([left], [right]) => left.localeCompare(right))
  return (
    <section className="coverage-section" aria-labelledby="coverage-title">
      <div className="section-heading">
        <div>
          <p className="eyebrow">Cobertura</p>
          <h3 id="coverage-title">Cobertura da análise</h3>
          <p className="muted">
            Métricas calculadas dos workers, correlação, fluxos e achados deste run.
          </p>
        </div>
        <span className="count-pill" aria-label={`${highlighted.length + others.length} métricas`}>
          {highlighted.length + others.length}
        </span>
      </div>
      <dl className="coverage-grid coverage-grid--highlight">
        {highlighted.map(([key, label]) => (
          <div key={key} className="coverage-card">
            <dt>{label}</dt>
            <dd>{metrics[key]}</dd>
          </div>
        ))}
      </dl>
      {others.length > 0 ? (
        <details className="coverage-details">
          <summary>Outras métricas de cobertura ({others.length})</summary>
          <dl className="coverage-grid">
            {others.map(([key, value]) => (
              <div key={key} className="coverage-card coverage-card--other">
                <dt className="code-inline">{key}</dt>
                <dd>{value}</dd>
              </div>
            ))}
          </dl>
        </details>
      ) : null}
    </section>
  )
}

export function OverviewView({ runId, query, onNavigate }: ArchitectureViewProps) {
  const [summary, setSummary] = useState<RunSummary | null>(null)
  const [overview, setOverview] = useState<Overview | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const findingsState = useFindings(runId)
  const findingsIndex = useMemo(
    () => indexFindings(findingsState.findings ?? []),
    [findingsState.findings],
  )

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    Promise.all([
      api.runSummary(runId, controller.signal),
      api.overview(runId, controller.signal),
    ])
      .then(([nextSummary, nextOverview]) => {
        if (!active) return
        setSummary(nextSummary)
        setOverview(nextOverview)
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
  }, [runId, reloadToken])

  const moduleKeys = useMemo(
    () => new Set(overview?.modules.map((module) => module.key) ?? []),
    [overview],
  )
  const names = useMemo(() => {
    const map = new Map<string, string>()
    for (const module of overview?.modules ?? []) map.set(module.key, module.name)
    for (const destination of overview?.destinations ?? []) map.set(destination.key, destination.name)
    return map
  }, [overview])

  const graphNodes = useMemo(() => {
    if (!overview) return []
    const modules = overview.modules.map((module) =>
      graphNodeFromSummary(
        {
          key: module.key,
          kind: 'module',
          name: module.name,
          qualifiedName: module.qualifiedName,
          layer: null,
        },
        {
          badge: `${module.totals.nodes} nós`,
          sublabel: `Módulo · ${module.totals.types} tipos · ${module.totals.functions} funções`,
          findingBadge: findingBadgeForNode(findingsIndex, module.key),
          selected: query.node === module.key,
        },
      ),
    )
    const destinations = overview.destinations.map((destination) =>
      graphNodeFromSummary(destination, {
        badge: destination.kind === 'table' ? 'Tabela' : 'Externo',
        findingBadge: findingBadgeForNode(findingsIndex, destination.key),
        selected: query.node === destination.key,
      }),
    )
    return [...modules, ...destinations]
  }, [overview, query.node, findingsIndex])

  const graphEdges = useMemo<GraphEdgeInput[]>(
    () =>
      (overview?.aggregatedEdges ?? []).map((edge) => ({
        id: `${edge.fromKey}|${edge.toKey}|${edge.kind}`,
        source: edge.fromKey,
        target: edge.toKey,
        data: {
          label: edgeLabel(edge.kind, edge.count),
          kind: edge.kind,
          tone: edgeTone(edge.kind),
          inferred: false,
          async: false,
          findingBadge: null,
        },
      })),
    [overview],
  )

  if (loading && !overview) return <LoadingState label="Carregando visão geral…" />
  if (error && !overview) {
    return <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
  }

  return (
    <section className="analysis-view overview-view" aria-labelledby="overview-view-title">
      <div className="page-heading page-heading--hero">
        <div>
          <p className="eyebrow">Arquitetura</p>
          <h2 id="overview-view-title">Visão geral</h2>
          <p className="page-heading__lead">
            Módulos, destinos agregados e relações entre componentes do modelo publicado.
          </p>
        </div>
        <button
          type="button"
          className="button button--secondary"
          onClick={() => setReloadToken((value) => value + 1)}
          disabled={loading}
        >
          {loading ? 'Atualizando…' : 'Atualizar visão'}
        </button>
      </div>

      {error ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}
      {summary ? (
        <div className="panel panel--flush">
          <CoverageCard summary={summary} />
        </div>
      ) : null}

      {overview ? (
        <>
          {graphNodes.length === 0 ? (
            <EmptyState>Nenhum módulo no modelo publicado.</EmptyState>
          ) : (
            <div className="panel graph-panel">
              <div className="section-heading">
                <div>
                  <p className="eyebrow">Mapa</p>
                  <h3>Mapa agregado</h3>
                  <p className="muted">
                    {overview.modules.length} módulos · {overview.destinations.length} destinos ·{' '}
                    {overview.aggregatedEdges.length} relações agregadas
                  </p>
                </div>
              </div>
              <FindingsBadgeNotice error={findingsState.error} onRetry={findingsState.reload} />
              <GraphCanvas
                nodes={graphNodes}
                edges={graphEdges}
                ariaLabel="Mapa agregado de módulos e destinos"
                onNodeClick={(nodeId) => {
                  if (moduleKeys.has(nodeId)) {
                    onNavigate({
                      view: 'module',
                      module: nodeId,
                      expand: null,
                      node: null,
                      evidence: null,
                    })
                  } else {
                    onNavigate({ node: nodeId, evidence: null })
                  }
                }}
              />
              <p className="muted graph-hint">
                Clique em um módulo para abrir o mapa do módulo ou em um destino para ver o painel
                do nó. As listas abaixo são o caminho textual equivalente.
              </p>
            </div>
          )}

          <div className="panel overview-list-panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Estrutura</p>
                <h3>Módulos ({overview.modules.length})</h3>
              </div>
            </div>
            {overview.modules.length === 0 ? (
              <p className="muted">Nenhum módulo encontrado.</p>
            ) : (
              <ul className="entity-list entity-list--cards">
                {overview.modules.map((module) => (
                  <li key={module.key} className="entity-item entity-item--module">
                    <div className="entity-item__body">
                      <p className="entity-item__title">
                        {module.name}{' '}
                        {findingBadgeForNode(findingsIndex, module.key) ? (
                          <span className="badge">{findingBadgeForNode(findingsIndex, module.key)}</span>
                        ) : null}
                      </p>
                      <p className="muted">
                        {module.qualifiedName ?? module.key} · {module.totals.nodes} nós ·{' '}
                        {module.totals.endpoints} endpoints · {module.totals.tables} tabelas ·{' '}
                        {module.totals.externalServices} serviços externos
                      </p>
                    </div>
                    <button
                      type="button"
                      className="button button--secondary"
                      onClick={() =>
                        onNavigate({
                          view: 'module',
                          module: module.key,
                          expand: null,
                          node: null,
                          evidence: null,
                        })
                      }
                    >
                      Abrir módulo {module.name}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>

          <div className="panel overview-list-panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Integrações</p>
                <h3>Destinos ({overview.destinations.length})</h3>
              </div>
            </div>
            {overview.destinationsTruncated ? (
              <p className="notice" role="status">
                Destinos truncados em 200 itens. Reduza o escopo ou use a busca global para localizar
                um nó específico.
              </p>
            ) : null}
            {overview.destinations.length === 0 ? (
              <p className="muted">Nenhuma tabela ou serviço externo no modelo.</p>
            ) : (
              <ul className="entity-list entity-list--cards">
                {overview.destinations.map((destination) => (
                  <li key={destination.key} className="entity-item entity-item--destination">
                    <div className="entity-item__body">
                      <p className="entity-item__title">
                        {destination.name}{' '}
                        {findingBadgeForNode(findingsIndex, destination.key) ? (
                          <span className="badge">
                            {findingBadgeForNode(findingsIndex, destination.key)}
                          </span>
                        ) : null}
                      </p>
                      <p className="muted">
                        {nodeKindLabel(destination.kind)} · {destination.layer ?? 'sem camada'} ·{' '}
                        <span className="code-inline">{destination.key}</span>
                      </p>
                    </div>
                    <button
                      type="button"
                      className="button button--secondary"
                      onClick={() => onNavigate({ node: destination.key, evidence: null })}
                    >
                      Selecionar destino {destination.name}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>

          <div className="panel overview-list-panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Relações</p>
                <h3>Relações agregadas ({overview.aggregatedEdges.length})</h3>
              </div>
            </div>
            {overview.aggregatedEdgesTruncated ? (
              <p className="notice" role="status">
                Relações agregadas truncadas em 500 itens; refine a análise ou consulte o mapa do
                módulo.
              </p>
            ) : null}
            {overview.aggregatedEdges.length === 0 ? (
              <p className="muted">Nenhuma relação agregada entre módulos e destinos.</p>
            ) : (
              <ul className="entity-list entity-list--cards">
                {overview.aggregatedEdges.map((edge) => (
                  <li
                    key={`${edge.fromKey}|${edge.toKey}|${edge.kind}`}
                    className="entity-item entity-item--edge"
                  >
                    <p>
                      <strong>{names.get(edge.fromKey) ?? edge.fromKey}</strong> →{' '}
                      <strong>{names.get(edge.toKey) ?? edge.toKey}</strong> ·{' '}
                      {edgeKindLabel(edge.kind)} ({edge.kind}) ×{edge.count}
                    </p>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </>
      ) : null}
    </section>
  )
}
