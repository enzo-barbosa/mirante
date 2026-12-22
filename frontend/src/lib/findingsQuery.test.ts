import { describe, expect, it } from 'vitest'
import {
  defaultFindingsQuery,
  findingsPath,
  findingsSearch,
  parseFindingsQuery,
} from './findingsQuery'

describe('findingsQuery', () => {
  it('faz parse e serialização de finding/evidence com chaves codificadas', () => {
    const key = 'finding:PERF-004:abc/def#1'
    const parsed = parseFindingsQuery(`?finding=${encodeURIComponent(key)}&evidence=ev-1`)
    expect(parsed).toEqual({ finding: key, evidence: 'ev-1' })
    expect(findingsSearch(parsed)).toContain('finding=finding%3APERF-004%3Aabc%2Fdef%231')
    expect(findingsSearch(parsed)).toContain('evidence=ev-1')
    expect(findingsPath('run 1', parsed)).toBe(
      `/runs/run%201/findings?finding=${encodeURIComponent(key)}&evidence=ev-1`,
    )
    expect(findingsPath('r1', defaultFindingsQuery())).toBe('/runs/r1/findings')
  })

  it('ignora chaves vazias/longas e mantém defaults', () => {
    expect(parseFindingsQuery('')).toEqual(defaultFindingsQuery())
    expect(parseFindingsQuery(`?finding=${'x'.repeat(513)}&evidence=%20`)).toEqual({
      finding: null,
      evidence: null,
    })
    expect(findingsSearch({ finding: null, evidence: null })).toBe('')
  })
})
