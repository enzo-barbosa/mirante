import { useCallback, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import {
  DARK_QUERY,
  ThemeContext,
  applyTheme,
  readThemePreference,
  resolveTheme,
  storeThemePreference,
  systemTheme,
} from './theme'
import type { ThemePreference, ThemeValue } from './theme'

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [preference, setPreferenceState] = useState<ThemePreference>(() => readThemePreference())
  const [prefersDark, setPrefersDark] = useState(() => systemTheme() === 'dark')
  const resolvedTheme = resolveTheme(preference, prefersDark)

  useEffect(() => {
    applyTheme(resolvedTheme)
  }, [resolvedTheme])

  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return
    const media = window.matchMedia(DARK_QUERY)
    setPrefersDark(media.matches)
    const onChange = (event: MediaQueryListEvent) => setPrefersDark(event.matches)
    if (typeof media.addEventListener === 'function') {
      media.addEventListener('change', onChange)
      return () => {
        media.removeEventListener('change', onChange)
      }
    }
    media.addListener?.(onChange)
    return () => {
      media.removeListener?.(onChange)
    }
  }, [])

  const setPreference = useCallback((next: ThemePreference) => {
    setPreferenceState(next)
    storeThemePreference(next)
  }, [])

  const value = useMemo<ThemeValue>(
    () => ({ preference, resolvedTheme, setPreference }),
    [preference, resolvedTheme, setPreference],
  )

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>
}
