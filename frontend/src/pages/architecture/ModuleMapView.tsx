import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import type { ModuleMap, ModuleOverview } from '../../api/client'
import { EmptyState, ErrorBanner, LoadingState } from '../../components/Feedback'
import { Link } from '../../lib/router'
import { aiPath, defaultAiQuery } from '../../lib/aiQuery'
import { FindingsBadgeNotice } from '../../components/FindingsBadgeNotice'
import { GraphCanvas } from '../../components/GraphCanvas'
import { DEFAULT_NEIGHBOR_LIMIT } from '../../lib/architectureQuery'
import { findingBadgeForEdge, findingBadgeForNode, indexFindings } from '../../lib/findingsModel'
import { useFindings } from '../../lib/useFindings'
import {
  edgeKindLabel,
  graphEdgeFromSummary,
  graphNodeFromSummary,
  nodeKindLabel,
} from '../../lib/graphModel'
import type { GraphEdgeInput, GraphNodeInput } from '../../lib/graphModel'
import type { ArchitectureViewProps } from './types'

const LIMIT_OPTIONS = [25, 50, 100, 200]

function nextLimit(current: number): number | null {
  const next = LIMIT_OPTIONS.find((value) => value > current)
  return next ?? null
}

export function ModuleMapView({ runId, query, onNavigate }: ArchitectureViewProps) {
  const [modules, setModules] = useState<ModuleOverview[] | null>(null)
  const [listLoading, setListLoading] = useState(false)
  const [listError, setListError] = useState<unknown>(null)
  const [listReloadToken, setListReloadToken] = useState(0)
  const [map, setMap] = useState<ModuleMap | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)
  const findingsState = useFindings(runId)
  const findingsIndex = useMemo(
    () => indexFindings(findingsState.findings ?? []),
    [findingsState.findings],
  )
  const currentLimit = query.limit ?? DEFAULT_NEIGHBOR_LIMIT

  useEffect(() => {
    if (query.module) return
    const controller = new AbortController()
    let active = true
    setModules(null)
    setListLoading(true)
    setListError(null)
    api
      .overview(runId, controller.signal)
      .then((overview) => {
        if (active) setModules(overview.modules)
      })
      .catch((err: unknown) => {
        if (!active || controller.signal.aborted) return
        setListError(err)
      })
      .finally(() => {
        if (active) setListLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [runId, query.module, listReloadToken])

  useEffect(() => {
    if (!query.module) {
      setMap(null)
      return
    }
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    setMap(null)
    api
      .moduleMap(
        runId,
        query.module,
        { expand: query.expand, limit: query.limit ?? undefined },
        controller.signal,
      )
      .then((result) => {
        if (active) setMap(result)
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
  }, [runId, query.module, query.expand, query.limit, reloadToken])

  const graphNodes = useMemo<GraphNodeInput[]>(() => {
    if (!map) return []
    const byKey = new Map<string, GraphNodeInput>()
    for (const group of map.groups) {
      for (const node of group.nodes) {
        byKey.set(
          node.key,
          graphNodeFromSummary(node, {
            badge: group.stereotype === 'unknown' ? null : group.stereotype,
            findingBadge: findingBadgeForNode(findingsIndex, node.key),
            selected: query.node === node.key,
          }),
        )
      }
    }
    for (const node of map.surrounding) {
      byKey.set(
        node.key,
        graphNodeFromSummary(node, {
          badge:
            node.kind === 'endpoint'
              ? 'Endpoint'
              : node.kind === 'table'
                ? 'Tabela'
                : 'Externo',
          findingBadge: findingBadgeForNode(findingsIndex, node.key),
          selected: query.node === node.key,
        }),
      )
    }
    for (const node of map.expandedFunctions?.items ?? []) {
      byKey.set(
        node.key,
        graphNodeFromSummary(node, {
          badge: 'Função',
          findingBadge: findingBadgeForNode(findingsIndex, node.key),
          selected: query.node === node.key,
        }),
      )
    }
    return [...byKey.values()]
  }, [map, query.node, findingsIndex])

  const graphEdges = useMemo<GraphEdgeInput[]>(
    () =>
      (map?.edges ?? []).map((edge) =>
        graphEdgeFromSummary(edge, {
          findingBadge: findingBadgeForEdge(findingsIndex, edge.key),
        }),
      ),
    [map, findingsIndex],
  )

  const increaseLimit = () => {
    const next = nextLimit(currentLimit)
    if (next !== null) onNavigate({ limit: next === DEFAULT_NEIGHBOR_LIMIT ? null : next })
  }

  if (!query.module) {
    return (
      <section className="analysis-view module-view" aria-labelledby="module-picker-title">
        <div className="page-heading page-heading--hero">
          <div>
            <p className="eyebrow">Arquitetura</p>
            <h2 id="module-picker-title">Mapa do módulo</h2>
            <p className="page-heading__lead">
              Selecione um módulo para abrir seu mapa de tipos, camadas e entorno.
            </p>
          </div>
        </div>
        {listLoading && !modules ? <LoadingState label="Carregando módulos…" /> : null}
        {listError ? (
          <ErrorBanner
            error={listError}
            onRetry={() => setListReloadToken((value) => value + 1)}
          />
        ) : null}
        {modules ? (
          modules.length === 0 ? (
            <EmptyState>Nenhum módulo no modelo publicado.</EmptyState>
          ) : (
            <ul className="entity-list entity-list--cards module-picker">
              {modules.map((module) => (
                <li key={module.key} className="entity-item entity-item--module">
                  <div className="entity-item__body">
                    <p className="entity-item__title">{module.name}</p>
                    <p className="muted">
                      {module.qualifiedName ?? module.key} · {module.totals.nodes} nós ·{' '}
                      {module.totals.types} tipos · {module.totals.functions} funções
                    </p>
                  </div>
                  <button
                    type="button"
                    className="button button--primary"
                    onClick={() =>
                      onNavigate({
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
          )
        ) : null}
      </section>
    )
  }

  if (loading && !map) return <LoadingState label="Carregando mapa do módulo…" />
  if (error && !map) {
    return <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
  }
  if (!map) return null

  const expanded = map.expandedFunctions
  return (
    <section className="analysis-view module-view" aria-labelledby="module-map-title">
      <div className="page-heading page-heading--hero">
        <div>
          <p className="eyebrow">Módulo</p>
          <h2 id="module-map-title">{map.module.name}</h2>
          <p className="page-heading__lead">
            {map.module.qualifiedName ?? map.module.key} · {map.module.layer ?? 'sem camada'}
          </p>
        </div>
        <div className="card__actions module-view__actions">
          <div className="field field--inline">
            <label htmlFor="module-map-limit">Limite da projeção</label>
            <select
              id="module-map-limit"
              value={currentLimit}
              onChange={(event) => {
                const value = Number(event.target.value)
                onNavigate({ limit: value === DEFAULT_NEIGHBOR_LIMIT ? null : value })
              }}
            >
              {LIMIT_OPTIONS.map((value) => (
                <option key={value} value={value}>
                  {value}
                </option>
              ))}
            </select>
          </div>
          <Link
            className="button button--secondary"
            to={aiPath(runId, {
              ...defaultAiQuery(),
              targetKind: 'module',
              targetKey: map.module.key,
            })}
            aria-label={`Explicar módulo ${map.module.name} com IA`}
          >
            Explicar módulo com IA
          </Link>
        </div>
      </div>

      {error ? (
        <ErrorBanner error={error} onRetry={() => setReloadToken((value) => value + 1)} />
      ) : null}

      <div className="panel graph-panel">
        <FindingsBadgeNotice error={findingsState.error} onRetry={findingsState.reload} />
        <div className="section-heading">
          <div>
            <p className="eyebrow">Mapa</p>
            <h3>Mapa de tipos e entorno</h3>
            <p className="muted">
              {map.groups.length} grupos · {map.surrounding.length} itens no entorno ·{' '}
              {map.edges.length} relações visíveis
            </p>
          </div>
          <button
            type="button"
            className="button button--secondary"
            onClick={() => setReloadToken((value) => value + 1)}
            disabled={loading}
          >
            {loading ? 'Atualizando…' : 'Atualizar mapa'}
          </button>
        </div>
        {graphNodes.length === 0 ? (
          <EmptyState>Este módulo não possui tipos ou componentes para exibir.</EmptyState>
        ) : (
          <>
            <GraphCanvas
              nodes={graphNodes}
              edges={graphEdges}
              ariaLabel={`Mapa do módulo ${map.module.name}`}
              onNodeClick={(nodeId) => onNavigate({ node: nodeId, evidence: null })}
            />
            <p className="muted graph-hint">
              Clique em um nó para abrir o painel. Expanda um tipo na lista abaixo para incluir suas
              funções; a lista textual é o caminho alternativo acessível.
            </p>
          </>
        )}
        {map.edgesTruncated ? (
          <p className="notice" role="status">
            Relações truncadas em {currentLimit} itens.{' '}
            {nextLimit(currentLimit) !== null ? (
              <button type="button" className="button button--ghost" onClick={increaseLimit}>
                Aumentar limite
              </button>
            ) : (
              'Reduza o escopo pelos grupos ou use a busca global.'
            )}
          </p>
        ) : null}
      </div>

      <div className="panel">
        <div className="section-heading">
          <div>
            <p className="eyebrow">Camadas</p>
            <h3>Grupos por camada e estereótipo</h3>
          </div>
        </div>
        {map.groups.length === 0 ? (
          <p className="muted">Nenhum tipo ou componente UI neste módulo.</p>
        ) : (
          map.groups.map((group) => (
            <div key={`${group.layer}|${group.stereotype}`} className="group-block">
              <h4>
                {group.layer}{' '}
                <span className="badge">{group.stereotype}</span>{' '}
                <span className="muted">({group.count})</span>
              </h4>
              {group.truncated ? (
                <p className="notice" role="status">
                  Grupo truncado: mostrando {group.nodes.length} de {group.count} nós.{' '}
                  {nextLimit(currentLimit) !== null ? (
                    <button type="button" className="button button--ghost" onClick={increaseLimit}>
                      Aumentar limite
                    </button>
                  ) : (
                    'Limite máximo atingido; reduza o escopo nos grupos.'
                  )}
                </p>
              ) : null}
              <ul className="entity-list entity-list--cards">
                {group.nodes.map((node) => (
                  <li key={node.key} className="entity-item">
                    <div className="entity-item__body">
                      <p className="entity-item__title">
                        {node.name}{' '}
                        {findingBadgeForNode(findingsIndex, node.key) ? (
                          <span className="badge">{findingBadgeForNode(findingsIndex, node.key)}</span>
                        ) : null}
                      </p>
                      <p className="muted">
                        {nodeKindLabel(node.kind)} · {node.qualifiedName ?? node.key}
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
                          query.expand === node.key
                            ? `Recolher funções de ${node.name} (${node.key})`
                            : `Expandir funções de ${node.name} (${node.key})`
                        }
                        onClick={() =>
                          onNavigate({
                            expand: query.expand === node.key ? null : node.key,
                          })
                        }
                      >
                        {query.expand === node.key
                          ? `Recolher funções de ${node.name}`
                          : `Expandir funções de ${node.name}`}
                      </button>
                    </div>
                  </li>
                ))}
              </ul>
            </div>
          ))
        )}
      </div>

      {expanded ? (
        <div className="panel">
          <div className="section-heading">
            <div>
              <p className="eyebrow">Detalhe</p>
              <h3>Funções expandidas ({expanded.total})</h3>
              <p className="muted code-inline">{expanded.typeKey}</p>
            </div>
            <button
              type="button"
              className="button button--secondary"
              onClick={() => onNavigate({ expand: null })}
            >
              Recolher funções
            </button>
          </div>
          {expanded.truncated ? (
            <p className="notice" role="status">
              Funções truncadas em {currentLimit} itens.{' '}
              {nextLimit(currentLimit) !== null ? (
                <button type="button" className="button button--ghost" onClick={increaseLimit}>
                  Aumentar limite
                </button>
              ) : (
                'Limite máximo atingido.'
              )}
            </p>
          ) : null}
          {expanded.items.length === 0 ? (
            <p className="muted">Nenhuma função registrada para este tipo.</p>
          ) : (
            <ul className="entity-list entity-list--cards">
              {expanded.items.map((node) => (
                <li key={node.key} className="entity-item">
                  <div className="entity-item__body">
                    <p className="entity-item__title">
                      {node.name}{' '}
                      {findingBadgeForNode(findingsIndex, node.key) ? (
                        <span className="badge">{findingBadgeForNode(findingsIndex, node.key)}</span>
                      ) : null}
                    </p>
                    <p className="muted">
                      {nodeKindLabel(node.kind)} · {node.qualifiedName ?? node.key} ·{' '}
                      {node.layer ?? 'sem camada'}
                    </p>
                  </div>
                  <button
                    type="button"
                    className="button button--secondary"
                    aria-label={`Selecionar ${node.name} (${node.key})`}
                    onClick={() => onNavigate({ node: node.key, evidence: null })}
                  >
                    Selecionar {node.name}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      ) : null}

      <div className="panel">
        <div className="section-heading">
          <div>
            <p className="eyebrow">Entorno</p>
            <h3>Ao redor do módulo ({map.surrounding.length})</h3>
          </div>
        </div>
        {map.surroundingTruncated ? (
          <p className="notice" role="status">
            Entorno truncado em {currentLimit} itens.{' '}
            {nextLimit(currentLimit) !== null ? (
              <button type="button" className="button button--ghost" onClick={increaseLimit}>
                Aumentar limite
              </button>
            ) : (
              'Limite máximo atingido.'
            )}
          </p>
        ) : null}
        {map.surrounding.length === 0 ? (
          <p className="muted">Nenhum endpoint, tabela ou serviço externo neste módulo.</p>
        ) : (
          <ul className="entity-list entity-list--cards">
            {map.surrounding.map((node) => (
              <li key={node.key} className="entity-item">
                <div className="entity-item__body">
                  <p className="entity-item__title">
                    {node.name}{' '}
                    {findingBadgeForNode(findingsIndex, node.key) ? (
                      <span className="badge">{findingBadgeForNode(findingsIndex, node.key)}</span>
                    ) : null}
                  </p>
                  <p className="muted">
                    {nodeKindLabel(node.kind)} · {node.layer ?? 'sem camada'} ·{' '}
                    <span className="code-inline">{node.key}</span>
                  </p>
                </div>
                <button
                  type="button"
                  className="button button--secondary"
                  aria-label={`Selecionar ${node.name} (${node.key})`}
                  onClick={() => onNavigate({ node: node.key, evidence: null })}
                >
                  Selecionar {node.name}
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>

      <div className="panel">
        <div className="section-heading">
          <div>
            <p className="eyebrow">Relações</p>
            <h3>Relações de maior sinal ({map.edges.length})</h3>
          </div>
        </div>
        {map.edges.length === 0 ? (
          <p className="muted">Nenhuma relação entre os nós visíveis neste recorte.</p>
        ) : (
          <ul className="entity-list entity-list--cards">
            {map.edges.map((edge) => (
              <li key={edge.key} className="entity-item entity-item--edge">
                <p>
                  <span className="code-inline">{shortNodeKey(edge.fromKey)}</span> →{' '}
                  <span className="code-inline">{shortNodeKey(edge.toKey)}</span> ·{' '}
                  {edgeKindLabel(edge.kind)} <span className="code-inline">({edge.kind})</span> ·{' '}
                  {edge.derivation}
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
    </section>
  )
}

function shortNodeKey(key: string): string {
  return key.split(':').pop() ?? key
}
