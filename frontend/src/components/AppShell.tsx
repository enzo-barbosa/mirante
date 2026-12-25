import { Link } from '../lib/router'
import { useState } from 'react'
import type { ReactNode } from 'react'
import { useAuth } from '../auth/AuthContext'
import { BrandMark } from './BrandMark'
import { ErrorBanner } from './Feedback'
import { ThemeToggle } from './ThemeToggle'

function userInitial(name: string): string {
  const trimmed = name.trim()
  return trimmed ? trimmed.slice(0, 1).toUpperCase() : '?'
}

export function AppShell({ children }: { children: ReactNode }) {
  const { user, logout } = useAuth()
  const [loggingOut, setLoggingOut] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const displayName = user ? user.displayName || user.email : ''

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
        <div className="shell__header-inner">
          <div className="shell__brand">
            <Link to="/" className="brand" aria-label="Mirante — Projetos">
              <BrandMark />
              <span className="brand__text">
                <span className="brand__name">Mirante</span>
                <span className="brand__tagline">Inteligência arquitetural</span>
              </span>
            </Link>
          </div>
          <nav className="shell__nav" aria-label="Principal">
            <Link to="/" className="shell__nav-link">
              Projetos
            </Link>
          </nav>
          <div className="shell__tools">
            <ThemeToggle hideLabel className="theme-control--header" />
            {user ? (
              <div className="shell__user">
                <span className="shell__avatar" aria-hidden="true">
                  {userInitial(displayName)}
                </span>
                <span className="shell__user-name" title={user.email}>
                  {displayName}
                </span>
              </div>
            ) : null}
            <button
              type="button"
              className="button button--ghost button--small"
              onClick={handleLogout}
              disabled={loggingOut}
            >
              {loggingOut ? 'Saindo…' : 'Sair'}
            </button>
          </div>
        </div>
      </header>
      {error ? <ErrorBanner error={error} /> : null}
      <main id="conteudo" className="shell__main">
        {children}
      </main>
    </div>
  )
}
