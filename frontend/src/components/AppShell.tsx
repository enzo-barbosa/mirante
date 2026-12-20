import { Link } from '../lib/router'
import { useState } from 'react'
import type { ReactNode } from 'react'
import { useAuth } from '../auth/AuthContext'
import { ErrorBanner } from './Feedback'

export function AppShell({ children }: { children: ReactNode }) {
  const { user, logout } = useAuth()
  const [loggingOut, setLoggingOut] = useState(false)
  const [error, setError] = useState<unknown>(null)

  const handleLogout = async () => {
    setLoggingOut(true)
    setError(null)
    try {
      await logout()
    } catch (err) {
      setError(err)
    } finally {
      setLoggingOut(false)
    }
  }

  return (
    <div className="shell">
      <a className="skip-link" href="#conteudo">
        Pular para o conteúdo
      </a>
      <header className="shell__header">
        <div className="shell__brand">
          <Link to="/" className="brand">
            Mirante
          </Link>
          <span className="shell__tagline">Inteligência arquitetural</span>
        </div>
        <nav className="shell__nav" aria-label="Principal">
          <Link to="/">Projetos</Link>
        </nav>
        <div className="shell__user">
          {user ? (
            <span title={user.email}>{user.displayName || user.email}</span>
          ) : null}
          <button
            type="button"
            className="button button--ghost"
            onClick={handleLogout}
            disabled={loggingOut}
          >
            {loggingOut ? 'Saindo…' : 'Sair'}
          </button>
        </div>
      </header>
      {error ? <ErrorBanner error={error} /> : null}
      <main id="conteudo" className="shell__main">
        {children}
      </main>
    </div>
  )
}
