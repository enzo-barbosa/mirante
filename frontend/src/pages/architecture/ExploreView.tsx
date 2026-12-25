import { useEffect, useMemo, useRef, useState } from 'react'
import { api } from '../../api/client'
import { EmptyState, ErrorBanner, LoadingState } from '../../components/Feedback'
import { FindingsBadgeNotice } from '../../components/FindingsBadgeNotice'
import { GraphCanvas } from '../../components/GraphCanvas'
import {
  DEFAULT_NEIGHBOR_LIMIT,
  effectiveNeighborLimit,
} from '../../lib/architectureQuery'
import type { NeighborDirection } from '../../lib/architectureQuery'
import {
  EXPLORE_HARD_NODE_LIMIT,
  EXPLORE_SOFT_NODE_LIMIT,
  emptyExploreGraph,
  mergeExploreGraph,
} from '../../lib/explore'
import type { ExploreGraph, ExploreLimit } from '../../lib/explore'
import { findingBadgeForEdge, findingBadgeForNode, indexFindings } from '../../lib/findingsModel'
import { derivationLabel } from '../../lib/format'
import { useFindings } from '../../lib/useFindings'
import {
  EDGE_KIND_LABELS,
  edgeKindLabel,
  graphEdgeFromSummary,
  graphNodeFromSummary,
  nodeKindLabel,
} from '../../lib/graphModel'
import type { GraphEdgeInput, GraphNodeInput } from '../../lib/graphModel'
import type { ArchitectureViewProps } from './types'

const LIMIT_OPTIONS = [25, 50, 100, 150, 200]

function nextLimit(current: number): number | null {
  return LIMIT_OPTIONS.find((value) => value > current) ?? null
}

export function ExploreView({ runId, query, onNavigate }: ArchitectureViewProps) {
  const nodeKey = query.node
  const direction = query.direction
  const kind = query.kind
  const limit = effectiveNeighborLimit(query)
  const filterKey = `${direction}|${kind ?? ''}|${limit}`

  const [graph, setGraph] = useState<ExploreGraph>(() => emptyExploreGraph())
  const graphRef = useRef(graph)
  const filtersRef = useRef(filterKey)
  const actionControllerRef = useRef<AbortController | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const [expandingKey, setExpandingKey] = useState<string | null>(null)
  const [actionError, setActionError] = useState<unknown>(null)
  const [responseTruncated, setResponseTruncated] = useState(false)
  const [limitNotice, setLimitNotice] = useState<ExploreLimit>('none')
  const [lastCappedKey, setLastCappedKey] = useState<string | null>(null)
  const [extended, setExtended] = useState(false)
  const findingsState = useFindings(runId)
  const findingsIndex = useMemo(
    () => indexFindings(findingsState.findings ?? []),
    [findingsState.findings],
  )

  const commitGraph = (next: ExploreGraph) => {
    graphRef.current = next
    setGraph(next)
  }

  useEffect(
    () => () => {
      actionControllerRef.current?.abort()
    },
    [],
  )

  useEffect(() => {
    if (!nodeKey) return
    const filtersChanged = filtersRef.current !== filterKey
    const currentGraph = graphRef.current
    if (!filtersChanged && currentGraph.nodes[nodeKey]) return
    if (filtersChanged) filtersRef.current = filterKey
    setExtended(false)
    setLimitNotice('none')
    setLastCappedKey(null)
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    setActionError(null)
    setResponseTruncated(false)
    commitGraph(emptyExploreGraph())
    Promise.all([
      api.node(runId, nodeKey, controller.signal),
      api.neighbors(runId, nodeKey, { direction, kind, limit }, controller.signal),
    ])
      .then(([detail, neighbors]) => {
        if (!active) return
        const merged = mergeExploreGraph(emptyExploreGraph(), detail, neighbors.items, false)
        commitGraph(merged.graph)
        setResponseTruncated(neighbors.truncated)
        setLimitNotice(merged.limit)
        setLastCappedKey(merged.limit === 'none' ? null : nodeKey)
        setExtended(false)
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
  }, [runId, nodeKey, filterKey, direction, kind, limit, reloadToken])

  const expandNode = async (key: string) => {
    actionControllerRef.current?.abort()
    const controller = new AbortController()
    actionControllerRef.current = controller
    setExpandingKey(key)
    setActionError(null)
    try {
      const neighbors = await api.neighbors(
        runId,
        key,
        { direction, kind, limit },
        controller.signal,
      )
      if (controller.signal.aborted) return
      const merged = mergeExploreGraph(
        graphRef.current,
        graphRef.current.nodes[key] ?? null,
        neighbors.items,
        extended,
      )
      commitGraph(merged.graph)
      setResponseTruncated((previous) => previous || neighbors.truncated)
      setLimitNotice(merged.limit)
      if (merged.limit !== 'none') setLastCappedKey(key)
    } catch (err) {
      if (!controller.signal.aborted) setActionError(err)
    } finally {
      if (actionControllerRef.current === controller) setExpandingKey(null)
    }
  }

  const amplify = async () => {
    const targetKey = lastCappedKey ?? nodeKey
    if (!targetKey) return
    actionControllerRef.current?.abort()
    const controller = new AbortController()
    actionControllerRef.current = controller
    setExpandingKey(targetKey)
    setActionError(null)
    try {
      const neighbors = await api.neighbors(
        runId,
        targetKey,
        { direction, kind, limit },
        controller.signal,
      )
      if (controller.signal.aborted) return
      setExtended(true)
      const merged = mergeExploreGraph(
        graphRef.current,
        graphRef.current.nodes[targetKey] ?? null,
        neighbors.items,
        true,
      )
      commitGraph(merged.graph)
      setResponseTruncated((previous) => previous || neighbors.truncated)
      setLimitNotice(merged.limit)
      setLastCappedKey(merged.limit === 'none' ? null : targetKey)
    } catch (err) {
      if (!controller.signal.aborted) setActionError(err)
    } finally {
      if (actionControllerRef.current === controller) setExpandingKey(null)
    }
  }

  const nodes = useMemo(
    () =>
      Object.values(graph.nodes).sort((left, right) =>
        left.key < right.key ? -1 : left.key > right.key ? 1 : 0,
      ),
    [graph.nodes],
  )
  const edges = useMemo(
    () =>
      Object.values(graph.edges).sort((left, right) =>
        left.key < right.key ? -1 : left.key > right.key ? 1 : 0,
      ),
    [graph.edges],
  )
  const names = useMemo(() => {
    const map = new Map<string, string>()
    for (const node of nodes) map.set(node.key, node.name)
    return map
  }, [nodes])

  const graphNodes = useMemo<GraphNodeInput[]>(
    () =>
      nodes.map((node) =>
        graphNodeFromSummary(node, {
          selected: query.node === node.key,
          badge: query.node === node.key ? 'Selecionado' : null,
          findingBadge: findingBadgeForNode(findingsIndex, node.key),
        }),
      ),
    [nodes, query.node, findingsIndex],
  )
  const graphEdges = useMemo<GraphEdgeInput[]>(
    () =>
      edges.map((edge) =>
        graphEdgeFromSummary(
          {
            key: edge.key,
            kind: edge.kind,
            fromKey: edge.fromKey,
            toKey: edge.toKey,
            derivation: edge.derivation,
          },
          {
            async: edge.attributes.mode === 'async',
            findingBadge: findingBadgeForEdge(findingsIndex, edge.key),
          },
        ),
      ),
    [edges, findingsIndex],
  )

  const selectedNode = nodeKey ? graph.nodes[nodeKey] : undefined
  const showInitialLoading = loading && !selectedNode && !error

  return (
    <section className="analysis-view explore-view" aria-labelledby="explore-view-title">
      <div className="page-heading page-heading--hero">
        <div>
          <p className="eyebrow">Arquitetura</p>
          <h2 id="explore-view-title">Exploração progressiva</h2>
          <p className="page-heading__lead">
            Expanda a vizinhança de um nó sob demanda, respeitando limites explícitos.
          </p>
        </div>
      </div>

      <div className="explore-controls panel panel--flush">
        <div className="field field--inline">
          <label htmlFor="explore-direction">Direção</label>
          <select
            id="explore-direction"
            value={query.direction}
            onChange={(event) =>
              onNavigate({ direction: event.target.value as NeighborDirection })
            }
          >
            <option value="both">Ambas</option>
            <option value="out">Saída</option>
            <option value="in">Entrada</option>
          </select>
        </div>
        <div className="field field--inline">
          <label htmlFor="explore-kind">Tipo de relação</label>
          <select
            id="explore-kind"
            value={query.kind ?? ''}
            onChange={(event) => onNavigate({ kind: event.target.value || null })}
          >
            <option value="">Todos</option>
            {Object.entries(EDGE_KIND_LABELS).map(([value, label]) => (
              <option key={value} value={value}>
                {label} ({value})
              </option>
            ))}
          </select>
        </div>
        <div className="field field--inline">
          <label htmlFor="explore-limit">Limite por consulta</label>
          <select
            id="explore-limit"
            value={limit}
            onChange={(event) => {
              const value = Number(event.target.value)
              onNavigate({
                limit: value === DEFAULT_NEIGHBOR_LIMIT ? null : value,
              })
            }}
          >
            {LIMIT_OPTIONS.map((value) => (
              <option key={value} value={value}>
                {value}
              </option>
            ))}
          </select>
        </div>
      </div>

      {!nodeKey ? (
        <EmptyState>
          Selecione um nó no mapa ou use a busca global (Ctrl+K) para iniciar a exploração.
        </EmptyState>
      ) : null}

      {nodeKey && showInitialLoading ? (
        <LoadingState label="Carregando vizinhança do nó…" />
      ) : null}
      {nodeKey && error && !selectedNode ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}

      {nodeKey && (selectedNode || (!loading && !error && nodes.length > 0)) ? (
        <>
          <div className="panel graph-panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Vizinhança</p>
                <h3>Explorando: {selectedNode?.name ?? nodeKey}</h3>
                <p className="muted">
                  {nodes.length} nós · {edges.length} relações · filtros aplicados na URL
                </p>
              </div>
            </div>
            <FindingsBadgeNotice error={findingsState.error} onRetry={findingsState.reload} />
            {limitNotice === 'soft' ? (
              <p className="notice" role="status">
                Limite inicial de {EXPLORE_SOFT_NODE_LIMIT} nós / 300 relações atingido. Amplie o
                orçamento até o teto de {EXPLORE_HARD_NODE_LIMIT} nós / 800 relações para continuar
                acumulando.{' '}
                <button
                  type="button"
                  className="button button--ghost"
                  onClick={() => void amplify()}
                  disabled={expandingKey !== null}
                >
                  {expandingKey ? 'Expandindo…' : 'Ampliar orçamento'}
                </button>
              </p>
            ) : null}
            {limitNotice === 'hard' ? (
              <p className="notice" role="status">
                Teto de {EXPLORE_HARD_NODE_LIMIT} nós / 800 relações atingido. Refine os filtros ou
                selecione outro foco para continuar.
              </p>
            ) : null}
            {responseTruncated ? (
              <p className="notice" role="status">
                A consulta de vizinhança foi truncada em {limit} itens.{' '}
                {nextLimit(limit) !== null ? (
                  <button
                    type="button"
                    className="button button--ghost"
                    onClick={() => {
                      const next = nextLimit(limit)
                      if (next !== null) {
                        onNavigate({
                          limit: next === DEFAULT_NEIGHBOR_LIMIT ? null : next,
                        })
                      }
                    }}
                  >
                    Aumentar limite
                  </button>
                ) : (
                  'Refine por direção ou tipo de relação.'
                )}
              </p>
            ) : null}
            {actionError ? (
              <ErrorBanner
                error={actionError}
                onRetry={() => nodeKey && void expandNode(nodeKey)}
              />
            ) : null}

            {graphNodes.length > 0 ? (
              <GraphCanvas
                nodes={graphNodes}
                edges={graphEdges}
                ariaLabel="Mapa de exploração da vizinhança"
                onNodeClick={(nodeId) => onNavigate({ node: nodeId, evidence: null })}
              />
            ) : null}
            <p className="muted graph-hint">
              Clique em um nó para selecioná-lo no painel. Use “Expandir vizinhança” nas listas
              abaixo para acumular vizinhos sob demanda.
            </p>
          </div>

          <div className="panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Nós</p>
                <h3>Nós no grafo ({nodes.length})</h3>
              </div>
            </div>
            <ul className="entity-list entity-list--cards">
              {nodes.map((node) => (
                <li key={node.key} className="entity-item">
                  <div className="entity-item__body">
                    <p className="entity-item__title">
                      {node.name}{' '}
                      {query.node === node.key ? <span className="badge">Selecionado</span> : null}{' '}
                      {findingBadgeForNode(findingsIndex, node.key) ? (
                        <span className="badge">{findingBadgeForNode(findingsIndex, node.key)}</span>
                      ) : null}
                    </p>
                    <p className="muted">
                      {nodeKindLabel(node.kind)} · {node.layer ?? 'sem camada'} ·{' '}
                      <span className="code-inline">{node.key}</span>
                    </p>
                  </div>
                  <div className="card__actions">
                    <button
                      type="button"
                      className="button button--secondary"
                      aria-label={`Selecionar ${node.name} (${node.key})`}
                      onClick={() => onNavigate({ node: node.key, evidence: null })}
                    >
                      Selecionar {node.name}
                    </button>
                    <button
                      type="button"
                      className="button button--ghost"
                      aria-label={
                        expandingKey === node.key
                          ? `Expandindo ${node.name} (${node.key})`
                          : `Expandir vizinhança de ${node.name} (${node.key})`
                      }
                      onClick={() => void expandNode(node.key)}
                      disabled={expandingKey !== null}
                    >
                      {expandingKey === node.key
                        ? `Expandindo ${node.name}…`
                        : `Expandir vizinhança de ${node.name}`}
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          </div>

          <div className="panel">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Relações</p>
                <h3>Relações no grafo ({edges.length})</h3>
              </div>
            </div>
            {edges.length === 0 ? (
              <p className="muted">Nenhuma relação retornada para este nó e filtros.</p>
            ) : (
              <ul className="entity-list entity-list--cards">
                {edges.map((edge) => (
                  <li key={edge.key} className="entity-item entity-item--edge">
                    <p>
                      <span className="code-inline">{names.get(edge.fromKey) ?? edge.fromKey}</span>{' '}
                      → <span className="code-inline">{names.get(edge.toKey) ?? edge.toKey}</span>{' '}
                      · {edgeKindLabel(edge.kind)}{' '}
                      <span className="code-inline">({edge.kind})</span> ·{' '}
                      {derivationLabel(edge.derivation)}
                      {edge.attributes.mode === 'async' ? ' · async' : ''}
                      {findingBadgeForEdge(findingsIndex, edge.key) ? (
                        <>
                          {' '}
                          <span className="badge">{findingBadgeForEdge(findingsIndex, edge.key)}</span>
                        </>
                      ) : null}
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
