import type { Finding } from '../../api/client'
import { aiPath, defaultAiQuery } from '../../lib/aiQuery'
import { architecturePath, defaultArchitectureQuery } from '../../lib/architectureQuery'
import { categoryLabel, confidenceLabel } from '../../lib/findingsModel'
import { flowsPath } from '../../lib/flowsQuery'
import { Link } from '../../lib/router'

interface FindingDetailProps {
  runId: string
  finding: Finding
  onClose: () => void
  onOpenEvidence: (evidenceId: string) => void
}

function TextList({ items }: { items: string[] }) {
  if (items.length === 0) return <p className="muted">Nenhum item registrado.</p>
  return (
    <ul className="finding-text-list">
      {items.map((item, index) => (
        <li key={`${index}-${item}`}>{item}</li>
      ))}
    </ul>
  )
}

export function FindingDetail({
  runId,
  finding,
  onClose,
  onOpenEvidence,
}: FindingDetailProps) {
  const nodeKeys = finding.anchors.nodeKeys
  const edgeKeys = finding.anchors.edgeKeys
  const flowKeys = finding.anchors.flowKeys
  const hasAnchors = nodeKeys.length + edgeKeys.length + flowKeys.length > 0
  return (
    <aside className="side-panel finding-detail" aria-label="Detalhe do achado">
      <div className="side-panel__header">
        <h2>Detalhe do achado</h2>
        <div className="card__actions">
          <Link
            className="button button--secondary"
            to={aiPath(runId, {
              ...defaultAiQuery(),
              targetKind: 'finding',
              targetKey: finding.key,
            })}
            aria-label={`Explicar achado ${finding.title} com IA`}
          >
            Explicar achado com IA
          </Link>
          <button type="button" className="button button--ghost" onClick={onClose}>
            Fechar achado
          </button>
        </div>
      </div>

      <div className="finding-detail__heading">
        <div className="finding-detail__badges">
          <span className="badge">{categoryLabel(finding.category)}</span>
          <span className="badge">Confiança {confidenceLabel(finding.confidence)}</span>
        </div>
        <h3>{finding.title}</h3>
        <p className="muted">
          <span className="code-inline">{finding.ruleId}</span> · versão {finding.ruleVersion}
        </p>
        <p className="code-inline">{finding.key}</p>
      </div>

      <p className="finding-detail__summary">{finding.summary}</p>

      <section className="finding-section" aria-labelledby="finding-anchors-title">
        <h4 id="finding-anchors-title">Âncoras</h4>
        {!hasAnchors ? <p className="muted">Sem âncoras registradas.</p> : null}
        {nodeKeys.length > 0 ? (
          <>
            <h5>Nós</h5>
            <ul className="anchor-list" aria-label="Âncoras de nó">
              {nodeKeys.map((key) => (
                <li key={key} className="anchor-list__item">
                  <Link
                    className="button button--secondary button--small"
                    to={architecturePath(runId, {
                      ...defaultArchitectureQuery(),
                      view: 'explore',
                      node: key,
                    })}
                    aria-label={`Ver nó ${key}`}
                  >
                    Ver nó
                  </Link>
                  <span className="code-inline anchor-list__key">{key}</span>
                </li>
              ))}
            </ul>
          </>
        ) : null}
        {flowKeys.length > 0 ? (
          <>
            <h5>Fluxos</h5>
            <ul className="anchor-list" aria-label="Âncoras de fluxo">
              {flowKeys.map((key) => (
                <li key={key} className="anchor-list__item">
                  <Link
                    className="button button--secondary button--small"
                    to={flowsPath(runId, { flow: key, step: null, evidence: null })}
                    aria-label={`Ver fluxo ${key}`}
                  >
                    Ver fluxo
                  </Link>
                  <span className="code-inline anchor-list__key">{key}</span>
                </li>
              ))}
            </ul>
          </>
        ) : null}
        {edgeKeys.length > 0 ? (
          <>
            <h5>Relações</h5>
            <ul className="anchor-list" aria-label="Âncoras de relação">
              {edgeKeys.map((key) => (
                <li key={key} className="anchor-list__item">
                  <span className="code-inline anchor-list__key">{key}</span>
                </li>
              ))}
            </ul>
          </>
        ) : null}
      </section>

      <section className="finding-section" aria-labelledby="finding-evidence-title">
        <h4 id="finding-evidence-title">Evidências ({finding.evidenceIds.length})</h4>
        {finding.evidenceIds.length === 0 ? (
          <p className="muted">Nenhuma evidência registrada.</p>
        ) : (
          <ul className="evidence-list">
            {finding.evidenceIds.map((evidenceId) => (
              <li key={evidenceId} className="evidence-item">
                <span className="code-inline evidence-item__path">{evidenceId}</span>
                <button
                  type="button"
                  className="button button--secondary button--small"
                  aria-label={`Ver trecho da evidência ${evidenceId}`}
                  onClick={() => onOpenEvidence(evidenceId)}
                >
                  Ver trecho
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="finding-section" aria-labelledby="finding-assumptions-title">
        <h4 id="finding-assumptions-title">Premissas</h4>
        <TextList items={finding.assumptions} />
      </section>

      <section className="finding-section" aria-labelledby="finding-verification-title">
        <h4 id="finding-verification-title">Verificação</h4>
        <TextList items={finding.verification} />
      </section>

      <section className="finding-section" aria-labelledby="finding-recommendation-title">
        <h4 id="finding-recommendation-title">Recomendação</h4>
        <p>
          <strong>Ação:</strong> {finding.recommendation.action}
        </p>
        <p>
          <strong>Benefício esperado:</strong> {finding.recommendation.expectedBenefit}
        </p>
        <h5>Riscos</h5>
        <TextList items={finding.recommendation.risks} />
      </section>

      <section className="finding-section" aria-labelledby="finding-refutation-title">
        <h4 id="finding-refutation-title">O que refutaria</h4>
        <TextList items={finding.refutation} />
      </section>

      <section className="finding-section" aria-labelledby="finding-inputs-title">
        <h4 id="finding-inputs-title">Insumos</h4>
        <pre className="code-block">{JSON.stringify(finding.inputs ?? {}, null, 2)}</pre>
      </section>
    </aside>
  )
}
