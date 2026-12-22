import type { FlowDetail, FlowEdgeSummary, FlowStepView } from '../api/client'
import { findingBadgeLabel, stepFindingCount } from './findingsModel'
import type { FindingsIndex } from './findingsModel'
import {
  GRAPH_NODE_HEIGHT,
  GRAPH_NODE_WIDTH,
  edgeKindLabel,
  edgeTone,
  nodeKindLabel,
} from './graphModel'
import type { GraphEdgeInput, GraphNodeInput } from './graphModel'

export interface FlowGraphModel {
  nodes: GraphNodeInput[]
  edges: GraphEdgeInput[]
}

export function flowStepBadge(step: FlowStepView): string {
  if (!step.parentStepKey) return 'entrada'
  if (step.cycleTargetStepKey) return 'ciclo'
  if (!step.isPrimary) return `ramo ${step.branchIndex}`
  return 'principal'
}

export function flowEdgeLabel(edge: FlowEdgeSummary): string {
  const parts = [edgeKindLabel(edge.kind)]
  if (edge.derivation === 'inferred') parts.push('inferida')
  if (edge.attributes.mode === 'async') parts.push('async')
  return parts.join(' · ')
}

export function buildFlowGraph(
  detail: FlowDetail,
  selectedStepKey: string | null,
  findingsIndex?: FindingsIndex,
): FlowGraphModel {
  const nodes: GraphNodeInput[] = detail.steps.map((step) => {
    const findingCount = findingsIndex
      ? stepFindingCount(findingsIndex, step.nodeKey, step.viaEdge?.key ?? null)
      : 0
    return {
      id: step.stepKey,
      width: GRAPH_NODE_WIDTH,
      height: GRAPH_NODE_HEIGHT,
      data: {
        label: step.node.name,
        sublabel: `${nodeKindLabel(step.node.kind)} · ${step.stepKey} · ${
          step.node.layer ?? 'sem camada'
        }`,
        kind: step.node.kind,
        badge: flowStepBadge(step),
        findingBadge: findingBadgeLabel(findingCount),
        title: `${step.nodeKey} (${step.stepKey})`,
        unresolved: step.node.kind === 'unresolved',
        selected: selectedStepKey === step.stepKey,
      },
    }
  })

  const edges: GraphEdgeInput[] = []
  for (const step of detail.steps) {
    const viaEdge = step.viaEdge
    if (step.parentStepKey && viaEdge) {
      const inferred = viaEdge.derivation === 'inferred'
      const async = viaEdge.attributes.mode === 'async'
      edges.push({
        id: `${step.stepKey}:${viaEdge.key}`,
        source: step.parentStepKey,
        target: step.stepKey,
        data: {
          label: flowEdgeLabel(viaEdge),
          kind: viaEdge.kind,
          tone: edgeTone(viaEdge.kind),
          inferred,
          async,
          findingBadge: findingsIndex
            ? findingBadgeLabel(
                findingsIndex.byEdge.get(viaEdge.key)?.size ?? 0,
              )
            : null,
        },
      })
    } else if (step.parentStepKey && step.cycleTargetStepKey) {
      edges.push({
        id: `step:${step.stepKey}`,
        source: step.parentStepKey,
        target: step.stepKey,
        data: {
          label: 'ciclo',
          kind: 'cycle',
          tone: 'cycle',
          inferred: false,
          async: false,
          findingBadge: null,
        },
      })
    }
    if (step.cycleTargetStepKey) {
      edges.push({
        id: `cycle:${step.stepKey}:${step.cycleTargetStepKey}`,
        source: step.stepKey,
        target: step.cycleTargetStepKey,
        data: {
          label: 'ciclo · retorno',
          kind: 'cycle',
          tone: 'cycle',
          inferred: false,
          async: false,
          findingBadge: null,
        },
      })
    }
  }
  return { nodes, edges }
}
