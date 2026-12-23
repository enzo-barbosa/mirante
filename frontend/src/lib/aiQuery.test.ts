import { describe, expect, it } from 'vitest'
import { aiPath, aiSearch, defaultAiQuery, parseAiQuery } from './aiQuery'

describe('aiQuery', () => {
  it('normaliza query de alvo e evidência', () => {
    expect(defaultAiQuery()).toEqual({ targetKind: null, targetKey: null, evidence: null })
    expect(
      parseAiQuery('?targetKind=module&targetKey=module%3Amaven%3Ax&evidence=ev-1'),
    ).toEqual({
      targetKind: 'module',
      targetKey: 'module:maven:x',
      evidence: 'ev-1',
    })
  })

  it('descarta kind inválido, alvo incompleto e chaves longas', () => {
    expect(parseAiQuery('?targetKind=question&targetKey=flow%3A1')).toEqual({
      targetKind: null,
      targetKey: null,
      evidence: null,
    })
    expect(parseAiQuery('?targetKind=flow')).toEqual({
      targetKind: null,
      targetKey: null,
      evidence: null,
    })
    expect(parseAiQuery('?targetKind=flow&targetKey=')).toEqual({
      targetKind: null,
      targetKey: null,
      evidence: null,
    })
    expect(parseAiQuery(`?targetKind=flow&targetKey=${'x'.repeat(513)}`)).toEqual({
      targetKind: null,
      targetKey: null,
      evidence: null,
    })
    expect(parseAiQuery('?evidence=' + 'e'.repeat(513))).toEqual({
      targetKind: null,
      targetKey: null,
      evidence: null,
    })
  })

  it('serializa busca e caminho codificando chaves', () => {
    const query = {
      targetKind: 'finding' as const,
      targetKey: 'finding:PERF-001:a/b#c',
      evidence: 'ev-1',
    }
    expect(aiSearch(query)).toBe(
      '?targetKind=finding&targetKey=finding%3APERF-001%3Aa%2Fb%23c&evidence=ev-1',
    )
    expect(aiPath('run 1', query)).toBe(
      `/runs/run%201/ai?targetKind=finding&targetKey=finding%3APERF-001%3Aa%2Fb%23c&evidence=ev-1`,
    )
    expect(aiPath('r1', defaultAiQuery())).toBe('/runs/r1/ai')
    expect(aiSearch(defaultAiQuery())).toBe('')
  })
})
