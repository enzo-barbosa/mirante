import type { Finding } from '../api/client'

export interface FindingsIndex {
  total: number
  byNode: Map<string, Set<string>>
  byEdge: Map<string, Set<string>>
  byFlow: Map<string, Set<string>>
}

export function emptyFindingsIndex(): FindingsIndex {
  return {
    total: 0,
    byNode: new Map(),
    byEdge: new Map(),
    byFlow: new Map(),
  }
}

export function indexFindings(findings: Finding[]): FindingsIndex {
  const index = emptyFindingsIndex()
  index.total = findings.length
  const add = (target: Map<string, Set<string>>, key: string, findingKey: string) => {
    const current = target.get(key) ?? new Set<string>()
    current.add(findingKey)
    target.set(key, current)
  }
  for (const finding of findings) {
    for (const key of finding.anchors.nodeKeys ?? []) add(index.byNode, key, finding.key)
    for (const key of finding.anchors.edgeKeys ?? []) add(index.byEdge, key, finding.key)
    for (const key of finding.anchors.flowKeys ?? []) add(index.byFlow, key, finding.key)
  }
  return index
}

export function nodeFindingCount(index: FindingsIndex, key: string): number {
  return index.byNode.get(key)?.size ?? 0
}

export function edgeFindingCount(index: FindingsIndex, key: string): number {
  return index.byEdge.get(key)?.size ?? 0
}

export function flowFindingCount(index: FindingsIndex, key: string): number {
  return index.byFlow.get(key)?.size ?? 0
}

export function stepFindingCount(index: FindingsIndex, nodeKey: string, edgeKey: string | null): number {
  const keys = new Set<string>()
  for (const key of index.byNode.get(nodeKey) ?? []) keys.add(key)
  if (edgeKey) {
    for (const key of index.byEdge.get(edgeKey) ?? []) keys.add(key)
  }
  return keys.size
}

export function findingBadgeLabel(count: number): string | null {
  if (count <= 0) return null
  return count === 1 ? '1 achado' : `${count} achados`
}

export function findingBadgeForNode(index: FindingsIndex, key: string): string | null {
  return findingBadgeLabel(nodeFindingCount(index, key))
}

export function findingBadgeForEdge(index: FindingsIndex, key: string): string | null {
  return findingBadgeLabel(edgeFindingCount(index, key))
}

export function findingBadgeForFlow(index: FindingsIndex, key: string): string | null {
  return findingBadgeLabel(flowFindingCount(index, key))
}

export function categoryLabel(category: string): string {
  switch (category) {
    case 'risk_pattern':
      return 'Padrão de risco'
    case 'opportunity':
      return 'Oportunidade'
    case 'structural_fact':
      return 'Fato estrutural'
    case 'hypothesis':
      return 'Hipótese'
    default:
      return category
  }
}

export function confidenceLabel(confidence: string): string {
  switch (confidence) {
    case 'high':
      return 'Alta'
    case 'medium':
      return 'Média'
    case 'low':
      return 'Baixa'
    default:
      return confidence
  }
}
