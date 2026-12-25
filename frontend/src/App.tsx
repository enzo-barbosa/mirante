import { useEffect } from 'react'
import { AuthProvider, useAuth } from './auth/AuthContext'
import { AppShell } from './components/AppShell'
import { ErrorBanner, LoadingState } from './components/Feedback'
import { RouterProvider, useRouter } from './lib/router'
import { ThemeProvider } from './lib/ThemeProvider'
import { DashboardPage } from './pages/DashboardPage'
import { LoginPage } from './pages/LoginPage'
import { ProjectPage } from './pages/ProjectPage'
import { RunPage } from './pages/RunPage'

function NotFoundPage() {
  const { navigate } = useRouter()
  return (
    <section className="panel">
      <h1>Página não encontrada</h1>
      <p className="muted">O endereço acessado não existe no Mirante.</p>
      <button type="button" className="button button--primary" onClick={() => navigate('/')}>
        Ir para projetos
      </button>
    </section>
  )
}

function AppRoutes() {
  const { user, loading, bootError } = useAuth()
  const { route, navigate } = useRouter()

  useEffect(() => {
    if (loading) return
    if (!user && route.name !== 'login') navigate('/login', { replace: true })
    if (user && route.name === 'login') navigate('/', { replace: true })
  }, [loading, user, route.name, navigate])

  useEffect(() => {
    let title = 'Mirante'
    if (loading) {
      title = 'Carregando — Mirante'
    } else if (!user) {
      title = 'Entrar — Mirante'
    } else if (route.name === 'login') {
      title = 'Redirecionando — Mirante'
    } else if (route.name === 'dashboard') {
      title = 'Projetos — Mirante'
    } else if (route.name === 'project') {
      title = 'Projeto — Mirante'
    } else if (route.name === 'run') {
      const section =
        route.section === 'architecture'
          ? 'Arquitetura'
          : route.section === 'flows'
            ? 'Fluxos'
            : route.section === 'findings'
              ? 'Achados'
              : 'IA'
      title = `${section} — Análise — Mirante`
    } else {
      title = 'Página não encontrada — Mirante'
    }
    document.title = title
  }, [loading, user, route])

  if (loading) {
    return (
      <main className="auth-page">
        <LoadingState label="Verificando sessão…" />
      </main>
    )
  }

  if (!user) {
    if (bootError) {
      return (
        <main className="auth-page">
          <div className="auth-card">
            <h1 className="auth-card__title">Mirante</h1>
            <ErrorBanner error={bootError} />
          </div>
        </main>
      )
    }
    return <LoginPage />
  }

  if (route.name === 'login') {
    return <LoadingState label="Redirecionando…" />
  }

  return (
    <AppShell>
      {route.name === 'dashboard' ? <DashboardPage /> : null}
      {route.name === 'project' ? <ProjectPage projectId={route.projectId} /> : null}
      {route.name === 'run' ? (
        <RunPage runId={route.runId} section={route.section} />
      ) : null}
      {route.name === 'notFound' ? <NotFoundPage /> : null}
    </AppShell>
  )
}

export default function App() {
  return (
    <ThemeProvider>
      <RouterProvider>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </RouterProvider>
    </ThemeProvider>
  )
}
