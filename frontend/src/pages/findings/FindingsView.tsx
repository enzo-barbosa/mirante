import { useMemo } from 'react'
import type { Finding } from '../../api/client'
import { EvidenceDrawer } from '../../components/EvidenceDrawer'
import { EmptyState, ErrorBanner, LoadingState } from '../../components/Feedback'
import { categoryLabel, confidenceLabel } from '../../lib/findingsModel'
import {
  defaultFindingsQuery,
  findingsPath,
  parseFindingsQuery,
} from '../../lib/findingsQuery'
import type { FindingsQuery } from '../../lib/findingsQuery'
import { Link, useRouter } from '../../lib/router'
import { useFindings } from '../../lib/useFindings'
import { FindingDetail } from './FindingDetail'

function anchorSummary(finding: Finding): string {
  const nodes = finding.anchors.nodeKeys.length
  const edges = finding.anchors.edgeKeys.length
  const flows = finding.anchors.flowKeys.length
  return `${nodes} nó(s) · ${edges} relação(ões) · ${flows} fluxo(s)`
}

export function FindingsView({ runId }: { runId: string }) {
  const { search, navigate } = useRouter()
  const query = useMemo(() => parseFindingsQuery(search), [search])
  const { findings, total, loading, error, reload } = useFindings(runId)

  const onNavigate = (patch: Partial<FindingsQuery>) => {
    navigate(findingsPath(runId, { ...query, ...patch }))
  }

  const selected = useMemo(() => {
    if (!query.finding || !findings) return null
    return findings.find((finding) => finding.key === query.finding) ?? null
  }, [findings, query.finding])
  const selectionMissing = Boolean(findings && query.finding && !selected)
  const sideVisible = Boolean(selected || query.evidence)

  return (
    <div
      className={
        sideVisible
          ? 'architecture-workspace architecture-workspace--with-panel'
          : 'architecture-workspace'
      }
    >
      <div className="architecture-main">
        <section className="analysis-view findings-view" aria-labelledby="findings-view-title">
          <div className="page-heading page-heading--hero">
            <div>
              <p className="eyebrow">Análise</p>
              <h2 id="findings-view-title">Achados</h2>
              <p className="page-heading__lead">
                Achados determinísticos publicados pelo motor de regras, com premissas,
                verificação, recomendação e evidências.
              </p>
            </div>
            <button
              type="button"
              className="button button--secondary"
              onClick={reload}
              disabled={loading}
            >
              {loading ? 'Atualizando…' : 'Atualizar achados'}
            </button>
          </div>

          {selectionMissing ? (
            <p className="notice" role="status">
              Achado “{query.finding}” não encontrado nesta análise.{' '}
              <button
                type="button"
                className="button button--ghost"
                onClick={() => onNavigate({ ...defaultFindingsQuery() })}
              >
                Limpar seleção
              </button>
            </p>
          ) : null}

          {loading && !findings ? <LoadingState label="Carregando achados…" /> : null}
          {error ? <ErrorBanner error={error} onRetry={reload} /> : null}

          {!loading && !error && findings && findings.length === 0 ? (
            <EmptyState>
              Nenhum achado determinístico publicado nesta análise. Achados aparecem somente
              quando uma regra encontra evidência suficiente com confiança adequada.
            </EmptyState>
          ) : null}

          {findings && findings.length > 0 ? (
            <section className="panel findings-panel" aria-labelledby="findings-list-title">
              <div className="section-heading">
                <div>
                  <p className="eyebrow">Regras determinísticas</p>
                  <h3 id="findings-list-title">
                    Achados publicados ({total > 0 ? total : findings.length})
                  </h3>
                  <p className="muted">
                    Selecione um achado para revisar âncoras, evidências, premissas e recomendação.
                  </p>
                </div>
              </div>
              <ul className="finding-list finding-list--cards" aria-label="Lista de achados">
                {findings.map((finding) => {
                  const active = selected?.key === finding.key
                  return (
                    <li key={finding.key}>
                      <Link
                        to={findingsPath(runId, { finding: finding.key, evidence: null })}
                        className={
                          active ? 'finding-item finding-item--active' : 'finding-item'
                        }
                        aria-current={active ? 'page' : undefined}
                        aria-label={`Abrir achado ${finding.title} (${finding.ruleId})`}
                      >
                        <span className="finding-item__title">{finding.title}</span>
                        <span className="finding-item__meta">
                          <span className="badge">{categoryLabel(finding.category)}</span>{' '}
                          <span className="badge">
                            Confiança {confidenceLabel(finding.confidence)}
                          </span>{' '}
                          <span className="code-inline">{finding.ruleId}</span> · v
                          {finding.ruleVersion}
                        </span>
                        <span className="muted finding-item__summary">{finding.summary}</span>
                        <span className="muted finding-item__anchors">
                          Âncoras: {anchorSummary(finding)} · Evidências:{' '}
                          {finding.evidenceIds.length}
                        </span>
                      </Link>
                    </li>
                  )
                })}
              </ul>
            </section>
          ) : null}
        </section>
      </div>

      {sideVisible ? (
        <div className="architecture-side">
          {selected ? (
            <FindingDetail
              runId={runId}
              finding={selected}
              onClose={() => onNavigate({ finding: null, evidence: null })}
              onOpenEvidence={(evidenceId) => onNavigate({ evidence: evidenceId })}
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
