import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { api, ApiError } from '../../api/client'
import type { AiStatus, AiTargetKind, Explanation } from '../../api/client'
import { EvidenceDrawer } from '../../components/EvidenceDrawer'
import { ErrorBanner, LoadingState } from '../../components/Feedback'
import { aiPath, parseAiQuery } from '../../lib/aiQuery'
import type { AiQuery } from '../../lib/aiQuery'
import { Link, runPath, useRouter } from '../../lib/router'

const KIND_LABELS: Record<AiTargetKind, string> = {
  module: 'Módulo',
  flow: 'Fluxo',
  finding: 'Achado',
}

const STATUS_LABELS: Record<string, string> = {
  answered: 'Respondida',
  insufficient_evidence: 'Sem evidência suficiente',
}

interface AiResultState {
  explanation: Explanation
  question: string | null
}

function targetLabel(kind: AiTargetKind): string {
  return KIND_LABELS[kind]
}

function explanationKindLabel(kind: Explanation['kind']): string {
  return kind === 'question' ? 'Pergunta' : KIND_LABELS[kind]
}

function usagePercent(used: number, limit: number): number {
  if (limit <= 0) return 0
  return Math.min(100, Math.max(0, (used / limit) * 100))
}

export function AiView({ runId }: { runId: string }) {
  const { search, navigate } = useRouter()
  const query = useMemo(() => parseAiQuery(search), [search])
  const [status, setStatus] = useState<AiStatus | null>(null)
  const [statusLoading, setStatusLoading] = useState(true)
  const [statusError, setStatusError] = useState<unknown>(null)
  const [statusReloadToken, setStatusReloadToken] = useState(0)
  const [consent, setConsent] = useState(false)
  const [question, setQuestion] = useState('')
  const [busy, setBusy] = useState<'explain' | 'ask' | null>(null)
  const [result, setResult] = useState<AiResultState | null>(null)
  const [submitError, setSubmitError] = useState<unknown>(null)
  const activeRequest = useRef<AbortController | null>(null)

  const onNavigate = (patch: Partial<AiQuery>) => {
    navigate(aiPath(runId, { ...query, ...patch }))
  }

  const refreshStatus = useCallback(() => {
    setStatusReloadToken((value) => value + 1)
  }, [])

  useEffect(() => {
    setStatus(null)
    setStatusError(null)
    setResult(null)
    setSubmitError(null)
    setQuestion('')
    setConsent(false)
    setBusy(null)
    return () => {
      activeRequest.current?.abort()
      activeRequest.current = null
    }
  }, [runId])

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    setStatusLoading(true)
    setStatusError(null)
    api
      .aiStatus(runId, controller.signal)
      .then((next) => {
        if (active) setStatus(next)
      })
      .catch((err: unknown) => {
        if (!active || controller.signal.aborted) return
        setStatusError(err)
      })
      .finally(() => {
        if (active) setStatusLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [runId, statusReloadToken])

  const runRequest = async (
    kind: 'explain' | 'ask',
    request: (signal: AbortSignal) => Promise<Explanation>,
    questionText: string | null,
  ) => {
    if (busy !== null || !consent || !status?.enabled) return
    const controller = new AbortController()
    activeRequest.current = controller
    setBusy(kind)
    setSubmitError(null)
    setResult(null)
    setConsent(false)
    try {
      const explanation = await request(controller.signal)
      if (controller.signal.aborted) return
      setResult({ explanation, question: questionText })
      refreshStatus()
    } catch (err: unknown) {
      if (controller.signal.aborted) return
      setSubmitError(err)
      if (
        err instanceof ApiError &&
        (err.code === 'AI_DISABLED' ||
          err.code === 'AI_QUOTA_EXCEEDED' ||
          err.code === 'AI_BUDGET_EXCEEDED')
      ) {
        refreshStatus()
      }
    } finally {
      if (activeRequest.current === controller) activeRequest.current = null
      if (!controller.signal.aborted) setBusy(null)
    }
  }

  const submitExplanation = () => {
    if (!query.targetKind || !query.targetKey) return
    void runRequest(
      'explain',
      (signal) => api.explain(runId, query.targetKind!, query.targetKey!, signal),
      null,
    )
  }

  const submitQuestion = () => {
    const trimmed = question.trim()
    if (!trimmed) return
    void runRequest('ask', (signal) => api.ask(runId, trimmed, signal), trimmed)
  }

  const sideVisible = Boolean(query.evidence)
  const enabled = Boolean(status?.enabled)
  const requestsPercent = status
    ? usagePercent(status.dailyRequestsUsed, status.dailyRequestsLimit)
    : 0
  const tokensPercent = status ? usagePercent(status.dailyTokensUsed, status.dailyTokensLimit) : 0

  return (
    <div
      className={
        sideVisible
          ? 'architecture-workspace architecture-workspace--with-panel'
          : 'architecture-workspace'
      }
    >
      <div className="architecture-main">
        <section className="analysis-view ai-view" aria-labelledby="ai-view-title">
          <div className="page-heading page-heading--hero">
            <div>
              <p className="eyebrow">IA</p>
              <h2 id="ai-view-title">IA — explicações e perguntas</h2>
              <p className="page-heading__lead">
                Interpretações geradas por IA a partir da análise publicada, sempre ancoradas em
                evidências validadas. A IA não altera o modelo, os fluxos nem os achados.
              </p>
            </div>
            <button
              type="button"
              className="button button--secondary"
              onClick={refreshStatus}
              disabled={statusLoading}
            >
              {statusLoading ? 'Atualizando…' : 'Atualizar status'}
            </button>
          </div>

          {statusLoading && !status ? <LoadingState label="Carregando status da IA…" /> : null}
          {statusError ? (
            <ErrorBanner error={statusError} onRetry={refreshStatus} />
          ) : null}

          {status ? (
            <section className="panel ai-status-panel" aria-labelledby="ai-status-title">
              <div className="section-heading">
                <div>
                  <p className="eyebrow">Configuração</p>
                  <h3 id="ai-status-title">Disponibilidade e uso</h3>
                </div>
              </div>
              <p className="ai-availability">
                <strong>IA {status.enabled ? 'habilitada' : 'desligada'}</strong>
                {status.enabled ? (
                  <>
                    {' '}
                    · provedor externo: <strong>{status.providerName}</strong>
                  </>
                ) : null}
              </p>
              {!status.enabled ? (
                <p className="notice" role="status">
                  A camada de IA está desligada nesta instância. O restante do Mirante continua
                  funcionando normalmente sem ela.
                </p>
              ) : null}
              <dl className="ai-status-grid ai-status-grid--cards">
                <div>
                  <dt>Provedor</dt>
                  <dd>{status.providerName}</dd>
                </div>
                <div>
                  <dt>Requisições hoje</dt>
                  <dd>
                    <span className="ai-metric">
                      {status.dailyRequestsUsed} / {status.dailyRequestsLimit}
                    </span>
                    <span
                      className="usage-meter"
                      role="progressbar"
                      aria-label="Uso diário de requisições de IA"
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={Math.round(requestsPercent)}
                    >
                      <span style={{ width: `${requestsPercent}%` }} />
                    </span>
                  </dd>
                </div>
                <div>
                  <dt>Tokens hoje</dt>
                  <dd>
                    <span className="ai-metric">
                      {status.dailyTokensUsed} / {status.dailyTokensLimit}
                    </span>
                    <span
                      className="usage-meter"
                      role="progressbar"
                      aria-label="Uso diário de tokens de IA"
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={Math.round(tokensPercent)}
                    >
                      <span style={{ width: `${tokensPercent}%` }} />
                    </span>
                  </dd>
                </div>
                <div>
                  <dt>Teto global mensal</dt>
                  <dd>{status.globalBudgetExhausted ? 'Esgotado' : 'Disponível'}</dd>
                </div>
              </dl>
            </section>
          ) : null}

          {enabled ? (
            <>
              <fieldset className="panel ai-consent">
                <legend>Consentimento para envio ao provedor externo</legend>
                <label className="ai-consent__label">
                  <input
                    type="checkbox"
                    checked={consent}
                    onChange={(event) => setConsent(event.target.checked)}
                    disabled={busy !== null}
                  />
                  <span>
                    Autorizo o envio de trechos selecionados desta análise para o provedor
                    externo <strong>{status?.providerName}</strong>.
                  </span>
                </label>
                <p className="muted">
                  Somente o contexto selecionado e redigido é enviado. A resposta é uma
                  interpretação e não altera o modelo nem os achados. O consentimento vale para
                  este envio e precisa ser marcado novamente no próximo.
                </p>
              </fieldset>

              <section className="panel ai-target-panel" aria-labelledby="ai-target-title">
                <div className="section-heading">
                  <div>
                    <p className="eyebrow">Alvo</p>
                    <h3 id="ai-target-title">Explicar um alvo da análise</h3>
                  </div>
                </div>
                {query.targetKind && query.targetKey ? (
                  <div className="ai-target-card">
                    <p>
                      Alvo selecionado: <strong>{targetLabel(query.targetKind)}</strong>{' '}
                      <span className="code-inline">{query.targetKey}</span>
                    </p>
                    <button
                      type="button"
                      className="button button--primary"
                      onClick={submitExplanation}
                      disabled={!consent || busy !== null}
                    >
                      {busy === 'explain' ? 'Gerando explicação…' : 'Gerar explicação'}
                    </button>
                  </div>
                ) : (
                  <>
                    <p className="muted">
                      Escolha um módulo, fluxo ou achado nas abas da análise para abrir a IA com o
                      alvo pré-selecionado. Nenhuma geração é disparada só por abrir o link.
                    </p>
                    <div className="card__actions">
                      <Link
                        className="button button--secondary"
                        to={runPath(runId, 'architecture')}
                      >
                        Abrir Arquitetura
                      </Link>
                      <Link className="button button--secondary" to={runPath(runId, 'flows')}>
                        Abrir Fluxos
                      </Link>
                      <Link className="button button--secondary" to={runPath(runId, 'findings')}>
                        Abrir Achados
                      </Link>
                    </div>
                  </>
                )}
              </section>

              <section className="panel ai-question-panel" aria-labelledby="ai-question-title">
                <div className="section-heading">
                  <div>
                    <p className="eyebrow">Pergunta</p>
                    <h3 id="ai-question-title">Pergunta livre</h3>
                  </div>
                </div>
                <div className="field">
                  <label htmlFor="ai-question">Pergunta sobre a análise</label>
                  <textarea
                    id="ai-question"
                    rows={4}
                    maxLength={2000}
                    value={question}
                    onChange={(event) => setQuestion(event.target.value)}
                    disabled={busy !== null}
                    aria-describedby="ai-question-help"
                  />
                </div>
                <p id="ai-question-help" className="muted ai-question-help">
                  {question.trim().length}/2000 caracteres · a resposta usa o modelo, fluxos,
                  achados e evidências do run e ferramentas read-only limitadas.
                </p>
                <button
                  type="button"
                  className="button button--primary"
                  onClick={submitQuestion}
                  disabled={!consent || busy !== null || !question.trim()}
                >
                  {busy === 'ask' ? 'Consultando a IA…' : 'Perguntar à IA'}
                </button>
              </section>
            </>
          ) : null}

          {busy !== null ? (
            <LoadingState
              label={busy === 'explain' ? 'Gerando explicação…' : 'Consultando a IA…'}
            />
          ) : null}

          {submitError ? (
            <div>
              <ErrorBanner error={submitError} />
              <p className="muted">
                A resposta não foi gerada. Verifique o erro, marque o consentimento novamente e
                reenvie quando quiser; não há repetição automática.
              </p>
            </div>
          ) : null}

          {result ? (
            <AiResult
              result={result}
              onOpenEvidence={(evidenceId) => onNavigate({ evidence: evidenceId })}
              onClear={() => {
                setResult(null)
                setSubmitError(null)
              }}
            />
          ) : null}
        </section>
      </div>

      {sideVisible ? (
        <div className="architecture-side">
          <EvidenceDrawer
            runId={runId}
            evidenceId={query.evidence!}
            onClose={() => onNavigate({ evidence: null })}
          />
        </div>
      ) : null}
    </div>
  )
}

function AiResult({
  result,
  onOpenEvidence,
  onClear,
}: {
  result: AiResultState
  onOpenEvidence: (evidenceId: string) => void
  onClear: () => void
}) {
  const { explanation, question } = result
  const manifest = explanation.contextManifest
  const isQuestion = explanation.kind === 'question'
  const gaps = explanation.gaps ?? []
  const claims = explanation.claims ?? []
  return (
    <section
      className="panel ai-result"
      aria-labelledby="ai-result-title"
      aria-live="polite"
    >
      <div className="section-heading">
        <div>
          <p className="eyebrow">Interpretação gerada por IA</p>
          <h3 id="ai-result-title">
            {isQuestion
              ? 'Resposta à pergunta'
              : `Explicação do ${explanationKindLabel(explanation.kind)}`}
          </h3>
        </div>
        <button type="button" className="button button--ghost" onClick={onClear}>
          Limpar resultado
        </button>
      </div>

      <p className="notice ai-disclaimer" role="note">
        Esta é uma interpretação gerada por IA, não um fato determinístico. Confira as citações
        nas evidências originais; o modelo e os achados determinísticos não são alterados.
      </p>

      {question ? (
        <p>
          <strong>Pergunta:</strong> {question}
        </p>
      ) : null}
      {!isQuestion && explanation.targetKey ? (
        <p>
          <strong>Alvo:</strong> {explanationKindLabel(explanation.kind)}{' '}
          <span className="code-inline">{explanation.targetKey}</span>
        </p>
      ) : null}
      <p className="muted ai-result__meta">
        {explanation.model.provider} · modelo {explanation.model.modelId} · prompt{' '}
        {explanation.promptVersion}
      </p>
      <p className="ai-result__status">
        <strong>Status:</strong> {STATUS_LABELS[explanation.status] ?? explanation.status}
      </p>

      {explanation.status === 'insufficient_evidence' || explanation.fallback ? (
        <p className="notice ai-fallback" role="status">
          {explanation.fallback?.trim() ? explanation.fallback : 'não há evidência na análise'}
        </p>
      ) : null}

      {claims.length > 0 ? (
        <section className="ai-section" aria-labelledby="ai-claims-title">
          <h4 id="ai-claims-title">Afirmações e citações</h4>
          <ol className="ai-claims" aria-label="Afirmações da explicação">
            {claims.map((claim, claimIndex) => (
              <li key={`${claimIndex}-${claim.text}`} className="ai-claim">
                <p>{claim.text}</p>
                <ul
                  className="ai-citations"
                  aria-label={`Citações da afirmação ${claimIndex + 1}`}
                >
                  {claim.citations.map((citation, citationIndex) => (
                    <li key={`${citation.evidenceId}-${citationIndex}`}>
                      <blockquote className="ai-quote">{citation.quote}</blockquote>
                      <div className="card__actions">
                        <span className="code-inline">{citation.evidenceId}</span>
                        <button
                          type="button"
                          className="button button--secondary"
                          aria-label={`Ver trecho da evidência ${citation.evidenceId}`}
                          onClick={() => onOpenEvidence(citation.evidenceId)}
                        >
                          Ver trecho
                        </button>
                      </div>
                    </li>
                  ))}
                </ul>
              </li>
            ))}
          </ol>
        </section>
      ) : null}

      {gaps.length > 0 ? (
        <section className="ai-section" aria-labelledby="ai-gaps-title">
          <h4 id="ai-gaps-title">Lacunas</h4>
          <ul className="ai-gaps">
            {gaps.map((gap, index) => (
              <li key={`${index}-${gap}`}>{gap}</li>
            ))}
          </ul>
        </section>
      ) : null}

      {manifest ? (
        <details className="ai-manifest">
          <summary>Contexto e modelo usados</summary>
          <dl className="ai-status-grid">
            <div>
              <dt>Versão do contexto</dt>
              <dd>{manifest.contextVersion}</dd>
            </div>
            <div>
              <dt>Tokens estimados</dt>
              <dd>
                {manifest.estimatedTokens} / {manifest.tokenBudget}
              </dd>
            </div>
            <div>
              <dt>Truncado</dt>
              <dd>{manifest.truncated ? 'Sim' : 'Não'}</dd>
            </div>
            <div>
              <dt>Redações</dt>
              <dd>{manifest.redactions}</dd>
            </div>
            <div>
              <dt>Evidências omitidas</dt>
              <dd>{manifest.omittedEvidence}</dd>
            </div>
            <div>
              <dt>Itens no contexto</dt>
              <dd>
                {manifest.nodeKeys.length} nó(s), {manifest.edgeKeys.length} relação(ões),{' '}
                {manifest.flowKeys.length} fluxo(s), {manifest.findingKeys.length} achado(s),{' '}
                {manifest.evidenceIds.length} evidência(s)
              </dd>
            </div>
          </dl>
        </details>
      ) : null}
    </section>
  )
}
