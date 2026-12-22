import { useCallback, useEffect, useState } from 'react'
import { api } from '../api/client'
import type { Finding } from '../api/client'

export interface FindingsState {
  findings: Finding[] | null
  total: number
  loading: boolean
  error: unknown
  reload: () => void
}

export function useFindings(runId: string, enabled = true): FindingsState {
  const [findings, setFindings] = useState<Finding[] | null>(null)
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(enabled)
  const [error, setError] = useState<unknown>(null)
  const [reloadToken, setReloadToken] = useState(0)

  useEffect(() => {
    if (!enabled) {
      setFindings(null)
      setTotal(0)
      setLoading(false)
      setError(null)
      return
    }
    const controller = new AbortController()
    let active = true
    setLoading(true)
    setError(null)
    api
      .findings(runId, controller.signal)
      .then((result) => {
        if (!active) return
        setFindings(result.items)
        setTotal(result.total)
      })
      .catch((err: unknown) => {
        if (!active || controller.signal.aborted) return
        setError(err)
        setFindings(null)
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
      controller.abort()
    }
  }, [runId, enabled, reloadToken])

  const reload = useCallback(() => setReloadToken((value) => value + 1), [])
  return { findings, total, loading, error, reload }
}
