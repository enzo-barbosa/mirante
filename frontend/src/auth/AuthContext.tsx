import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { api, ApiError } from '../api/client'
import type { User } from '../api/client'

interface AuthValue {
  user: User | null
  loading: boolean
  bootError: unknown
  loginLocal: (email: string, displayName: string) => Promise<void>
  logout: () => Promise<void>
}

const AuthContext = createContext<AuthValue | null>(null)

export function useAuth(): AuthValue {
  const value = useContext(AuthContext)
  if (!value) throw new Error('useAuth precisa de AuthProvider')
  return value
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [loading, setLoading] = useState(true)
  const [bootError, setBootError] = useState<unknown>(null)

  useEffect(() => {
    let active = true
    const onUnauthorized = () => {
      if (active) setUser(null)
    }
    window.addEventListener('mirante:unauthorized', onUnauthorized)
    api
      .me()
      .then((me) => {
        if (!active) return
        setUser(me)
        setBootError(null)
      })
      .catch((error: unknown) => {
        if (!active) return
        if (error instanceof ApiError && error.status === 401) {
          setUser(null)
          setBootError(null)
        } else {
          setBootError(error)
        }
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
      window.removeEventListener('mirante:unauthorized', onUnauthorized)
    }
  }, [])

  const loginLocal = useCallback(async (email: string, displayName: string) => {
    await api.localLogin(email, displayName)
    const me = await api.me()
    setUser(me)
    setBootError(null)
  }, [])

  const logout = useCallback(async () => {
    await api.logout()
    setUser(null)
  }, [])

  const value = useMemo<AuthValue>(
    () => ({ user, loading, bootError, loginLocal, logout }),
    [user, loading, bootError, loginLocal, logout],
  )
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
