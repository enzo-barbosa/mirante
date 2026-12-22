import { describe, expect, it } from 'vitest'
import type { Finding } from '../api/client'
import {
  categoryLabel,
  confidenceLabel,
  edgeFindingCount,
  findingBadgeLabel,
  flowFindingCount,
  indexFindings,
  nodeFindingCount,
  stepFindingCount,
} from './findingsModel'

function finding(key: string, overrides: Partial<Finding> = {}): Finding {
  return {
    key,
    ruleId: 'PERF-001',
    ruleVersion: '1',
    category: 'risk_pattern',
    confidence: 'high',
    title: 't',
    summary: 's',
    anchors: { nodeKeys: [], edgeKeys: [], flowKeys: [] },
    evidenceIds: ['ev-1'],
    assumptions: [],
    verification: ['v'],
    recommendation: { action: 'a', expectedBenefit: 'b', risks: [] },
    refutation: [],
    inputs: {},
    ...overrides,
  }
}

describe('findingsModel', () => {
  it('indexa achados por nó, aresta e fluxo sem duplicar no mesmo achado', () => {
    const a = finding('f1', {
      anchors: {
        nodeKeys: ['n1', 'n2', 'n1'],
        edgeKeys: ['e1'],
        flowKeys: ['fl1'],
      },
    })
    const b = finding('f2', {
      ruleId: 'PERF-002',
      category: 'opportunity',
      confidence: 'medium',
      anchors: { nodeKeys: ['n1'], edgeKeys: ['e1', 'e2'], flowKeys: ['fl1'] },
    })
    const index = indexFindings([a, b])
    expect(index.total).toBe(2)
    expect(nodeFindingCount(index, 'n1')).toBe(2)
    expect(nodeFindingCount(index, 'n2')).toBe(1)
    expect(edgeFindingCount(index, 'e1')).toBe(2)
    expect(edgeFindingCount(index, 'e2')).toBe(1)
    expect(flowFindingCount(index, 'fl1')).toBe(2)
    expect(stepFindingCount(index, 'n1', 'e1')).toBe(2)
    expect(stepFindingCount(index, 'n1', 'e2')).toBe(2)
    expect(stepFindingCount(index, 'none', null)).toBe(0)
  })

  it('formata badges e rótulos pt-BR', () => {
    expect(findingBadgeLabel(0)).toBeNull()
    expect(findingBadgeLabel(1)).toBe('1 achado')
    expect(findingBadgeLabel(3)).toBe('3 achados')
    expect(categoryLabel('risk_pattern')).toBe('Padrão de risco')
    expect(categoryLabel('opportunity')).toBe('Oportunidade')
    expect(categoryLabel('structural_fact')).toBe('Fato estrutural')
    expect(categoryLabel('hypothesis')).toBe('Hipótese')
    expect(categoryLabel('outra')).toBe('outra')
    expect(confidenceLabel('high')).toBe('Alta')
    expect(confidenceLabel('medium')).toBe('Média')
    expect(confidenceLabel('low')).toBe('Baixa')
    expect(confidenceLabel('x')).toBe('x')
  })
})
