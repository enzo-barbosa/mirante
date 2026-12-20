import { useState } from 'react'
import type { FormEvent } from 'react'
import { useAuth } from '../auth/AuthContext'
import { useRouter } from '../lib/router'
import { ErrorBanner } from '../components/Feedback'

export function LoginPage() {
  const { loginLocal, bootError } = useAuth()
  const { navigate } = useRouter()
  const [email, setEmail] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const showLocalLogin = import.meta.env.DEV || import.meta.env.MODE === 'test'

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setSubmitting(true)
    setError(null)
    try {
      await loginLocal(email, displayName)
      navigate('/', { replace: true })
    } catch (err) {
      setError(err)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <main className="auth-page">
      <div className="auth-card">
        <p className="eyebrow">Plataforma de análise arquitetural</p>
        <h1 className="auth-card__title">Mirante</h1>
        <p className="auth-card__lead">
          Envie um projeto, acompanhe a análise estática e navegue pelo modelo arquitetural com
          evidência.
        </p>
        {bootError ? <ErrorBanner error={bootError} /> : null}
        <div className="auth-card__actions">
          <a className="button button--primary" href="/oauth2/authorization/google">
            Entrar com Google
          </a>
        </div>
        {showLocalLogin ? (
          <section className="auth-card__local" aria-labelledby="local-login-title">
            <h2 id="local-login-title">Login local de desenvolvimento</h2>
            <p className="muted">
              Disponível somente em ambiente local/teste; não existe no build de produção.
            </p>
            {error ? <ErrorBanner error={error} /> : null}
            <form onSubmit={submit} className="form">
              <label className="field">
                <span>E-mail</span>
                <input
                  type="email"
                  value={email}
                  onChange={(event) => setEmail(event.target.value)}
                  required
                  autoComplete="email"
                />
              </label>
              <label className="field">
                <span>Nome de exibição (opcional)</span>
                <input
                  type="text"
                  value={displayName}
                  onChange={(event) => setDisplayName(event.target.value)}
                  maxLength={200}
                  autoComplete="name"
                />
              </label>
              <button type="submit" className="button button--secondary" disabled={submitting}>
                {submitting ? 'Entrando…' : 'Entrar no modo local'}
              </button>
            </form>
          </section>
        ) : null}
      </div>
    </main>
  )
}
