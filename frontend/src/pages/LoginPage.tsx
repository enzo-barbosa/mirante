import { useState } from 'react'
import type { FormEvent } from 'react'
import { useAuth } from '../auth/AuthContext'
import { useRouter } from '../lib/router'
import { BrandMark } from '../components/BrandMark'
import { ErrorBanner } from '../components/Feedback'
import { ThemeToggle } from '../components/ThemeToggle'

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
      <header className="auth-topbar">
        <div className="auth-brand">
          <BrandMark />
          <span>Mirante</span>
        </div>
        <ThemeToggle hideLabel />
      </header>
      <div className="auth-layout">
        <section className="auth-intro" aria-labelledby="auth-intro-title">
          <p className="eyebrow">Plataforma de análise arquitetural</p>
          <h1 id="auth-intro-title" className="auth-intro__title">
            Mirante
          </h1>
          <p className="auth-intro__lead">
            Envie um projeto, acompanhe a análise estática e navegue pelo modelo arquitetural com
            evidência — do componente ao banco, sem caixa-preta.
          </p>
          <ul className="auth-highlights">
            <li>
              <strong>Arquitetura em um mapa</strong>
              <span>Módulos, endpoints, serviços e tabelas em visões progressivas.</span>
            </li>
            <li>
              <strong>Fluxos com evidência</strong>
              <span>Siga uma operação do frontend ao backend e abra o trecho exato do código.</span>
            </li>
            <li>
              <strong>Análise determinística</strong>
              <span>Java/Spring e TypeScript/React extraídos sem executar o repositório.</span>
            </li>
          </ul>
        </section>

        <section className="auth-card" aria-labelledby="auth-card-title">
          <p className="eyebrow">Acesso</p>
          <h2 id="auth-card-title">Acesse sua conta</h2>
          <p className="auth-card__lead">
            Use sua conta Google para acessar seus projetos e análises.
          </p>
          {bootError ? <ErrorBanner error={bootError} /> : null}
          <div className="auth-card__actions">
            <a className="button button--primary button--large" href="/oauth2/authorization/google">
              Entrar com Google
            </a>
          </div>
          {showLocalLogin ? (
            <section className="auth-card__local" aria-labelledby="local-login-title">
              <h3 id="local-login-title">Login local de desenvolvimento</h3>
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
        </section>
      </div>
    </main>
  )
}
