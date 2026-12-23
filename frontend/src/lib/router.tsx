import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { AnchorHTMLAttributes, ReactNode } from 'react'

export type RunSection = 'architecture' | 'flows' | 'findings' | 'ai'

export type Route =
  | { name: 'login' }
  | { name: 'dashboard' }
  | { name: 'project'; projectId: string }
  | { name: 'run'; runId: string; section: RunSection }
  | { name: 'notFound' }

export function parseRoute(pathname: string): Route {
  const segments = pathname
    .split('/')
    .filter(Boolean)
    .map((segment) => {
      try {
        return decodeURIComponent(segment)
      } catch {
        return segment
      }
    })
  if (segments.length === 0) return { name: 'dashboard' }
  if (segments.length === 1 && segments[0] === 'login') return { name: 'login' }
  if (segments.length === 2 && segments[0] === 'projects' && segments[1]) {
    return { name: 'project', projectId: segments[1] }
  }
  if (segments.length >= 2 && segments.length <= 3 && segments[0] === 'runs' && segments[1]) {
    if (segments.length === 2) {
      return { name: 'run', runId: segments[1], section: 'architecture' }
    }
    if (
      segments[2] === 'architecture' ||
      segments[2] === 'flows' ||
      segments[2] === 'findings' ||
      segments[2] === 'ai'
    ) {
      return { name: 'run', runId: segments[1], section: segments[2] }
    }
  }
  return { name: 'notFound' }
}

export function runPath(runId: string, section: RunSection = 'architecture'): string {
  return `/runs/${encodeURIComponent(runId)}/${section}`
}

interface RouterValue {
  pathname: string
  search: string
  route: Route
  navigate: (to: string, options?: { replace?: boolean }) => void
}

const RouterContext = createContext<RouterValue | null>(null)

interface LocationState {
  pathname: string
  search: string
}

function currentLocation(): LocationState {
  if (typeof window === 'undefined') return { pathname: '/', search: '' }
  return { pathname: window.location.pathname, search: window.location.search }
}

export function RouterProvider({ children }: { children: ReactNode }) {
  const [location, setLocation] = useState<LocationState>(currentLocation)

  useEffect(() => {
    const onChange = () => setLocation(currentLocation())
    window.addEventListener('popstate', onChange)
    return () => window.removeEventListener('popstate', onChange)
  }, [])

  const navigate = useCallback((to: string, options?: { replace?: boolean }) => {
    const target = new URL(to, window.location.origin)
    const next = `${target.pathname}${target.search}${target.hash}`
    const current = `${window.location.pathname}${window.location.search}${window.location.hash}`
    if (next === current) return
    if (options?.replace) window.history.replaceState(null, '', next)
    else window.history.pushState(null, '', next)
    setLocation(currentLocation())
  }, [])

  const value = useMemo<RouterValue>(
    () => ({
      ...location,
      route: parseRoute(location.pathname),
      navigate,
    }),
    [location, navigate],
  )
  return <RouterContext.Provider value={value}>{children}</RouterContext.Provider>
}

export function useRouter(): RouterValue {
  const value = useContext(RouterContext)
  if (!value) throw new Error('useRouter precisa de RouterProvider')
  return value
}

interface LinkProps extends AnchorHTMLAttributes<HTMLAnchorElement> {
  to: string
}

export function Link({ to, onClick, children, ...rest }: LinkProps) {
  const { navigate } = useRouter()
  return (
    <a
      href={to}
      onClick={(event) => {
        onClick?.(event)
        if (
          event.defaultPrevented ||
          event.button !== 0 ||
          event.metaKey ||
          event.ctrlKey ||
          event.shiftKey ||
          event.altKey
        ) {
          return
        }
        event.preventDefault()
        navigate(to)
      }}
      {...rest}
    >
      {children}
    </a>
  )
}
