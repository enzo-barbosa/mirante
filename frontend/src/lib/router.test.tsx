import { describe, expect, it, afterEach } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import { Link, parseRoute, RouterProvider, runPath, useRouter } from './router'

describe('router', () => {
  afterEach(() => {
    window.history.replaceState(null, '', '/')
  })

  it('parseia rotas e deep links', () => {
    expect(parseRoute('/')).toEqual({ name: 'dashboard' })
    expect(parseRoute('/login')).toEqual({ name: 'login' })
    expect(parseRoute('/projects/p1')).toEqual({ name: 'project', projectId: 'p1' })
    expect(parseRoute('/runs/r1')).toEqual({
      name: 'run',
      runId: 'r1',
      section: 'architecture',
    })
    expect(parseRoute('/runs/r1/flows')).toEqual({
      name: 'run',
      runId: 'r1',
      section: 'flows',
    })
    expect(parseRoute('/runs/r1/findings')).toEqual({
      name: 'run',
      runId: 'r1',
      section: 'findings',
    })
    expect(parseRoute('/runs/r1/unknown')).toEqual({ name: 'notFound' })
    expect(parseRoute('/outra')).toEqual({ name: 'notFound' })
    expect(runPath('r 1', 'flows')).toBe('/runs/r%201/flows')
  })

  it('navega com History API e responde a popstate', () => {
    window.history.replaceState(null, '', '/')
    function Demo() {
      const { route, navigate } = useRouter()
      return (
        <div>
          <span data-testid="route">{route.name}</span>
          <Link to="/projects/p1">Projeto</Link>
          <button type="button" onClick={() => navigate('/login', { replace: true })}>
            Login
          </button>
        </div>
      )
    }
    render(
      <RouterProvider>
        <Demo />
      </RouterProvider>,
    )

    expect(screen.getByTestId('route')).toHaveTextContent('dashboard')
    fireEvent.click(screen.getByRole('link', { name: 'Projeto' }))
    expect(screen.getByTestId('route')).toHaveTextContent('project')
    expect(window.location.pathname).toBe('/projects/p1')

    fireEvent.click(screen.getByRole('button', { name: 'Login' }))
    expect(screen.getByTestId('route')).toHaveTextContent('login')
    expect(window.location.pathname).toBe('/login')

    window.history.replaceState(null, '', '/runs/r1/flows')
    fireEvent.popState(window)
    expect(screen.getByTestId('route')).toHaveTextContent('run')
  })
})
