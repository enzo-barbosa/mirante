import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import type { FlowDetail, FlowSummary, Flows } from '../../api/client'
import { EvidenceDrawer } from '../../components/EvidenceDrawer'
import { EmptyState, ErrorBanner, LoadingState } from '../../components/Feedback'
import { FindingsBadgeNotice } from '../../components/FindingsBadgeNotice'
import { GraphCanvas } from '../../components/GraphCanvas'
import { NodePanel } from '../../components/NodePanel'
import {
  architecturePath,
  defaultArchitectureQuery,
} from '../../lib/architectureQuery'
import { buildFlowGraph, flowStepBadge } from '../../lib/flowModel'
import { findingBadgeForFlow, findingBadgeLabel, indexFindings, stepFindingCount } from '../../lib/findingsModel'
import { aiPath, defaultAiQuery } from '../../lib/aiQuery'
import { defaultFlowsQuery, flowsPath, parseFlowsQuery } from '../../lib/flowsQuery'
import { derivationLabel } from '../../lib/format'
import { Link, useRouter } from '../../lib/router'
import type { FlowsQuery } from '../../lib/flowsQuery'
import { useFindings } from '../../lib/useFindings'

const SCOPE_LABELS: Record<string, string> = {
  backend: 'Backend',
  e2e: 'Ponta a ponta',
}

function scopeLabel(scope: string): string {
  return SCOPE_LABELS[scope] ?? scope
}

export function FlowsView({ runId }: { runId: string }) {
  const { search, navigate } = useRouter()
  const query = useMemo(() => parseFlowsQuery(search), [search])
  const [flows, setFlows] = useState<Flows | null>(null)
  const [listLoading, setListLoading] = useState(true)
  const [listError, setListError] = useState<unknown>(null)
  const [listReloadToken, setListReloadToken] = useState(0)
  const [detail, setDetail] = useState<FlowDetail | null>(null)
  const [detailLoading, setDetailLoading] = useState(false)
  const [detailError, setDetailError] = useState<unknown>(null)
  const [detailReloadToken, setDetailReloadToken] = useState(0)
  const findingsState = useFindings(runId)
  const findingsIndex = useMemo(
    () => indexFindings(findingsState.findings ?? []),
    [findingsState.findings],
  )

  const onNavigate = (patch: Partial<FlowsQuery>) => {
    navigate(flowsPath(runId, { ...query, ...patch }))
  }

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    setListLoading(true)
    setListError(null)
    api
      .flows(runId, controller.signal)
      .then((result) => {
        if (active) setFlows(result)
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
  }, [runId, listReloadToken])

  useEffect(() => {
    if (!query.flow) {
      setDetail(null)
      setDetailError(null)
      return
    }
    const controller = new AbortController()
    let active = true
    setDetailLoading(true)
    setDetailError(null)
    setDetail(null)
    api
      .flowDetail(runId, query.flow, controller.signal)
      .then((result) => {
        if (active) setDetail(result)
      })
      .catch((err: unknown) => {
        if (!active || controller.signal.aborted) return
        setDetailError(err)
      })
      .finally(() => {
        if (active) setDetailLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [runId, query.flow, detailReloadToken])

  const selectedStep = useMemo(() => {
    if (!detail || !query.step) return null
    return detail.steps.find((step) => step.stepKey === query.step) ?? null
  }, [detail, query.step])
  const stepNotFound = Boolean(detail && query.step && !selectedStep)
  const flowGraph = useMemo(
    () =>
      detail
        ? buildFlowGraph(detail, selectedStep?.stepKey ?? null, findingsIndex)
        : { nodes: [], edges: [] },
    [detail, selectedStep, findingsIndex],
  )
  const sideVisible = Boolean(selectedStep || query.evidence)

  return (
    <div
      className={
        sideVisible
          ? 'architecture-workspace architecture-workspace--with-panel'
          : 'architecture-workspace'
      }
    >
      <div className="architecture-main">
        <section className="analysis-view flows-view" aria-labelledby="flows-view-title">
          <div className="page-heading page-heading--hero">
            <div>
              <p className="eyebrow">Análise</p>
              <h2 id="flows-view-title">Fluxos de operação</h2>
              <p className="page-heading__lead">
                Caminhos derivados do modelo, com caminho principal, ramificações, ciclos e
                relações inferidas ou assíncronas em destaque.
              </p>
            </div>
            <button
              type="button"
              className="button button--secondary"
              onClick={() => setListReloadToken((value) => value + 1)}
              disabled={listLoading}
            >
              {listLoading ? 'Atualizando…' : 'Atualizar fluxos'}
            </button>
          </div>

          <FindingsBadgeNotice error={findingsState.error} onRetry={findingsState.reload} />
          <section className="panel" aria-labelledby="flow-list-title">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Catálogo</p>
                <h3 id="flow-list-title">
                  Fluxos disponíveis{flows ? ` (${flows.total})` : ''}
                </h3>
                <p className="muted">
                  Selecione um fluxo para abrir o DAG em camadas e a lista textual equivalente.
                </p>
              </div>
            </div>
            {listLoading && !flows ? <LoadingState label="Carregando fluxos…" /> : null}
            {listError ? (
              <ErrorBanner
                error={listError}
                onRetry={() => setListReloadToken((value) => value + 1)}
              />
            ) : null}
            {!listLoading && !listError && flows && flows.items.length === 0 ? (
              <EmptyState>Nenhum fluxo de operação publicado nesta análise.</EmptyState>
            ) : null}
            {flows && flows.items.length > 0 ? (
              <ul className="flow-list">
                {flows.items.map((flow) => (
                  <FlowListItem
                    key={flow.key}
                    runId={runId}
                    flow={flow}
                    active={query.flow === flow.key}
                    findingBadge={findingBadgeForFlow(findingsIndex, flow.key)}
                  />
                ))}
              </ul>
            ) : null}
          </section>

          {!query.flow ? (
            <EmptyState>
              Selecione um fluxo na lista para ver o DAG em camadas e a lista textual ordenada
              equivalente.
            </EmptyState>
          ) : null}

          {query.flow && detailLoading && !detail ? (
            <LoadingState label="Carregando fluxo…" />
          ) : null}

          {query.flow && detailError && !detail ? (
            <>
              <ErrorBanner
                error={detailError}
                onRetry={() => setDetailReloadToken((value) => value + 1)}
              />
              <button
                type="button"
                className="button button--secondary"
                onClick={() => onNavigate({ ...defaultFlowsQuery() })}
              >
                Limpar seleção de fluxo
              </button>
            </>
          ) : null}

          {detail ? (
            <section className="panel flow-detail-panel" aria-labelledby="flow-detail-title">
              <div className="section-heading">
                <div>
                  <p className="eyebrow">Fluxo {scopeLabel(detail.scope)}</p>
                  <h3 id="flow-detail-title">{detail.entryNode.name}</h3>
                  <p className="muted">
                    Entrada {detail.entryNode.name} ({detail.entryNode.kind}) · {detail.stepCount}{' '}
                    passos · builder v{detail.builderVersion} ·{' '}
                    <span className="code-inline">{detail.key}</span>
                  </p>
                </div>
                <div className="card__actions">
                  {detail.truncated ? <span className="badge">truncado</span> : null}
                  <Link
                    className="button button--secondary"
                    to={aiPath(runId, {
                      ...defaultAiQuery(),
                      targetKind: 'flow',
                      targetKey: detail.key,
                    })}
                    aria-label={`Explicar fluxo ${detail.entryNode.name} com IA`}
                  >
                    Explicar fluxo com IA
                  </Link>
                </div>
              </div>

              {detail.truncated ? (
                <p className="notice" role="status">
                  Fluxo truncado pelo orçamento do builder (profundidade/passos); a visualização
                  mostra os passos persistidos.
                </p>
              ) : null}
              {stepNotFound ? (
                <p className="notice" role="status">
                  Passo “{query.step}” não encontrado neste fluxo; selecione um passo na lista ou no
                  grafo.
                </p>
              ) : null}

              {detail.steps.length === 0 ? (
                <EmptyState>Fluxo sem passos persistidos.</EmptyState>
              ) : (
                <>
                  <div className="flow-graph">
                    <GraphCanvas
                      nodes={flowGraph.nodes}
                      edges={flowGraph.edges}
                      ariaLabel={`DAG do fluxo ${detail.entryNode.name}`}
                      onNodeClick={(stepKey) => onNavigate({ step: stepKey, evidence: null })}
                    />
                    <p className="muted graph-hint">
                      Clique em um passo no grafo ou na lista para abrir o painel do nó. A lista
                      textual ordenada abaixo é o caminho alternativo acessível.
                    </p>
                  </div>

                  <div className="flow-steps">
                    <div className="section-heading">
                      <div>
                        <p className="eyebrow">Sequência</p>
                        <h4>Lista textual ordenada</h4>
                      </div>
                      <span className="count-pill">{detail.stepCount}</span>
                    </div>
                    <ol className="flow-step-list" aria-label="Lista textual ordenada do fluxo">
                      {detail.steps.map((step) => {
                        const selected = query.step === step.stepKey
                        const via = step.viaEdge
                        return (
                          <li key={step.stepKey}>
                            <button
                              type="button"
                              className={
                                selected ? 'flow-step flow-step--selected' : 'flow-step'
                              }
                              aria-label={`Passo ${step.stepKey}: ${step.node.name} (${step.node.kind})`}
                              aria-pressed={selected}
                              onClick={() => onNavigate({ step: step.stepKey, evidence: null })}
                            >
                              <span className="flow-step__title">
                                <strong>{step.stepKey}</strong> · {step.node.name} ·{' '}
                                {flowStepBadge(step)}
                              </span>
                              <span className="muted">
                                Profundidade {step.depth} · pai {step.parentStepKey ?? '—'} ·{' '}
                                {step.isPrimary
                                  ? 'caminho principal'
                                  : `ramificação ${step.branchIndex}`}
                                {step.cycleTargetStepKey
                                  ? ` · ciclo → ${step.cycleTargetStepKey}`
                                  : ''}
                              </span>
                              <span className="muted">
                                {via
                                  ? `Via ${via.kind} · ${derivationLabel(via.derivation)}${
                                      via.attributes.mode === 'async' ? ' · async' : ''
                                    }`
                                  : 'Raiz do fluxo (sem relação de entrada)'}
                              </span>
                              <span className="code-inline">
                                {step.node.qualifiedName ?? step.node.key}
                              </span>
                            </button>
                            {findingBadgeLabel(
                              stepFindingCount(findingsIndex, step.nodeKey, via?.key ?? null),
                            ) ? (
                              <span className="badge">
                                {findingBadgeLabel(
                                  stepFindingCount(findingsIndex, step.nodeKey, via?.key ?? null),
                                )}
                              </span>
                            ) : null}
                          </li>
                        )
                      })}
                    </ol>
                  </div>
                </>
              )}
            </section>
          ) : null}
        </section>
      </div>

      {sideVisible ? (
        <div className="architecture-side">
          {selectedStep ? (
            <NodePanel
              runId={runId}
              nodeKey={selectedStep.nodeKey}
              showExplore
              onClose={() => onNavigate({ step: null, evidence: null })}
              onOpenEvidence={(evidenceId) => onNavigate({ evidence: evidenceId })}
              onExplore={(nodeKey) =>
                navigate(
                  architecturePath(runId, {
                    ...defaultArchitectureQuery(),
                    view: 'explore',
                    node: nodeKey,
                  }),
                )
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
  )
}

function FlowListItem({
  runId,
  flow,
  active,
  findingBadge,
}: {
  runId: string
  flow: FlowSummary
  active: boolean
  findingBadge: string | null
}) {
  return (
    <li>
      <Link
        to={flowsPath(runId, { flow: flow.key, step: null, evidence: null })}
        className={active ? 'flow-list__item flow-list__item--active' : 'flow-list__item'}
        aria-current={active ? 'page' : undefined}
        aria-label={`Abrir fluxo ${flow.entryNode.name} (${flow.key})`}
      >
        <span className="flow-list__name">
          {flow.entryNode.name} <span className="muted">· {scopeLabel(flow.scope)}</span>
        </span>
        <span className="muted">
          {flow.stepCount} passos · entrada {flow.entryNode.kind} · builder v{flow.builderVersion}
          {flow.truncated ? ' · truncado' : ''}
        </span>
      </Link>
      {findingBadge ? (
        <span className="badge" aria-label={`${findingBadge} neste fluxo`}>
          {findingBadge}
        </span>
      ) : null}
    </li>
  )
}
