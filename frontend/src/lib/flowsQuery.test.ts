import { describe, expect, it } from 'vitest'
import {
  defaultFlowsQuery,
  flowsPath,
  flowsSearch,
  parseFlowsQuery,
} from './flowsQuery'

describe('flowsQuery', () => {
  it('parseia padrões, chaves codificadas e ignora inválidos', () => {
    expect(parseFlowsQuery('')).toEqual(defaultFlowsQuery())
    expect(
      parseFlowsQuery(
        '?flow=flow%3Abackend%3Aabc&step=s2&evidence=ev-1',
      ),
    ).toEqual({
      flow: 'flow:backend:abc',
      step: 's2',
      evidence: 'ev-1',
    })
    expect(parseFlowsQuery('?flow=%20%20&step=&evidence=')).toEqual({
      flow: null,
      step: null,
      evidence: null,
    })
  })

  it('serializa e preserva round-trip com URL encoding', () => {
    const query = {
      flow: 'flow:backend:d9e57e6da2dbe94ec837faf4',
      step: 's4',
      evidence: 'ev-abc',
    }
    const path = flowsPath('run 1', query)
    expect(path).toMatch(/^\/runs\/run%201\/flows\?/)
    const url = new URL(path, 'http://localhost')
    expect(parseFlowsQuery(url.search)).toEqual(query)
    expect(flowsPath('r1', defaultFlowsQuery())).toBe('/runs/r1/flows')
    expect(flowsSearch(defaultFlowsQuery())).toBe('')
  })
})
