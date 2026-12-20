import { describe, expect, it } from 'vitest'
import {
  architecturePath,
  architectureSearch,
  defaultArchitectureQuery,
  effectiveNeighborLimit,
  parseArchitectureQuery,
} from './architectureQuery'

describe('architectureQuery', () => {
  it('parseia padrões e parâmetros válidos com decodificação', () => {
    expect(parseArchitectureQuery('')).toEqual(defaultArchitectureQuery())
    const parsed = parseArchitectureQuery(
      '?view=module&module=module%3Amaven%3Ashop&expand=type%3Ajava%3AFoo&node=function%3Ajava%3AF%23m%28%29&evidence=ev-1&direction=out&kind=calls&limit=100',
    )
    expect(parsed).toEqual({
      view: 'module',
      module: 'module:maven:shop',
      expand: 'type:java:Foo',
      node: 'function:java:F#m()',
      evidence: 'ev-1',
      direction: 'out',
      kind: 'calls',
      limit: 100,
    })
  })

  it('ignora visão, direção, limite e chaves inválidos', () => {
    const parsed = parseArchitectureQuery(
      '?view=unknown&direction=sideways&kind=%20%20&limit=201&module=%20%20&node=ok',
    )
    expect(parsed.view).toBe('overview')
    expect(parsed.direction).toBe('both')
    expect(parsed.kind).toBeNull()
    expect(parsed.limit).toBeNull()
    expect(parsed.module).toBeNull()
    expect(parsed.node).toBe('ok')
    expect(parseArchitectureQuery('?limit=0').limit).toBeNull()
    expect(parseArchitectureQuery('?limit=abc').limit).toBeNull()
    expect(parseArchitectureQuery('?limit=200').limit).toBe(200)
  })

  it('serializa omitindo padrões e preserva round-trip com URL encoding', () => {
    const query = {
      ...defaultArchitectureQuery(),
      view: 'explore' as const,
      node: 'function:java:com.example.Foo#bar(A/b:c)',
      direction: 'out' as const,
      kind: 'calls',
      limit: 200,
    }
    const path = architecturePath('run 1', query)
    expect(path).toMatch(/^\/runs\/run%201\/architecture\?/)
    const url = new URL(path, 'http://localhost')
    expect(parseArchitectureQuery(url.search)).toEqual(query)
    expect(architectureSearch(defaultArchitectureQuery())).toBe('')
    expect(effectiveNeighborLimit(defaultArchitectureQuery())).toBe(50)
  })
})
