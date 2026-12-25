import { useEffect, useId, useRef, useState } from 'react'
import { Background, Controls, Handle, MarkerType, Position, ReactFlow } from '@xyflow/react'
import type { Edge, Node, NodeProps } from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { fallbackLayout, normalizeLayoutRequest } from '../lib/layout'
import type { LayoutPosition, LayoutRequest, LayoutResult } from '../lib/layout'
import {
  GRAPH_CANVAS_PALETTES,
  edgeColor,
  nodeIcon,
  nodeKindLabel,
} from '../lib/graphModel'
import type {
  GraphEdgeData,
  GraphEdgeInput,
  GraphNodeData,
  GraphNodeInput,
  GraphTheme,
} from '../lib/graphModel'
import { useTheme } from '../lib/theme'
import { GraphLegend } from './GraphLegend'

export const DENSE_EDGE_THRESHOLD = 40

type ModelNode = Node<GraphNodeData, 'model'>
type ModelEdge = Edge<GraphEdgeData>

function ModelNodeView({ data }: NodeProps<ModelNode>) {
  return (
    <div
      className={`graph-node graph-node--${data.kind}${
        data.unresolved ? ' graph-node--unresolved' : ''
      }${data.selected ? ' graph-node--selected' : ''}`}
      title={data.title}
    >
      <Handle type="target" position={Position.Top} />
      <span className="graph-node__icon" aria-hidden="true">
        {nodeIcon(data.kind)}
      </span>
      <span className="graph-node__content">
        <span className="graph-node__label">{data.label}</span>
        <span className="graph-node__sublabel">{data.sublabel}</span>
      </span>
      {data.badge ? <span className="graph-node__badge">{data.badge}</span> : null}
      {data.findingBadge ? (
        <span className="graph-node__finding-badge">{data.findingBadge}</span>
      ) : null}
      <Handle type="source" position={Position.Bottom} />
    </div>
  )
}

const nodeTypes = { model: ModelNodeView }

interface LayoutState {
  signature: string
  result: LayoutResult
}

interface LayoutWorkerResponse {
  id: number
  result?: LayoutResult
  error?: string
}

interface GraphCanvasProps {
  nodes: GraphNodeInput[]
  edges: GraphEdgeInput[]
  onNodeClick?: (nodeId: string) => void
  ariaLabel?: string
}

export function GraphCanvas({ nodes, edges, onNodeClick, ariaLabel }: GraphCanvasProps) {
  const { resolvedTheme } = useTheme()
  const theme: GraphTheme = resolvedTheme === 'dark' ? 'dark' : 'light'
  const palette = GRAPH_CANVAS_PALETTES[theme]
  const legendId = useId()
  const [legendOpen, setLegendOpen] = useState(true)
  const [labelsOverride, setLabelsOverride] = useState<boolean | null>(null)

  const layoutEdges = edges.filter((edge) => edge.source !== edge.target)
  const layoutRequest: LayoutRequest = normalizeLayoutRequest({
    nodes: nodes.map((node) => ({ id: node.id, width: node.width, height: node.height })),
    edges: layoutEdges.map((edge) => ({
      id: edge.id,
      source: edge.source,
      target: edge.target,
    })),
  })
  const layoutSignature = JSON.stringify(layoutRequest)
  const requestRef = useRef(layoutRequest)
  requestRef.current = layoutRequest
  const [layout, setLayout] = useState<LayoutState | null>(null)
  const dense = edges.length > DENSE_EDGE_THRESHOLD
  const showEdgeLabels = labelsOverride ?? !dense

  useEffect(() => {
    setLabelsOverride(null)
  }, [layoutSignature])

  useEffect(() => {
    let cancelled = false
    let worker: Worker | null = null
    const request = requestRef.current
    const requestId = 1
    const finish = (result: LayoutResult) => {
      if (!cancelled) setLayout({ signature: layoutSignature, result })
    }
    if (typeof Worker !== 'undefined') {
      try {
        worker = new Worker(new URL('../lib/layout.worker.ts', import.meta.url), {
          type: 'module',
        })
        worker.onmessage = (event: MessageEvent<LayoutWorkerResponse>) => {
          if (cancelled) return
          const payload = event.data
          if (!payload || payload.id !== requestId) return
          if (payload.result) finish(payload.result)
          else finish(fallbackLayout(request))
          worker?.terminate()
          worker = null
        }
        worker.onerror = () => {
          if (cancelled) return
          finish(fallbackLayout(request))
          worker?.terminate()
          worker = null
        }
        worker.postMessage({ id: requestId, request })
      } catch {
        finish(fallbackLayout(request))
      }
    } else {
      finish(fallbackLayout(request))
    }
    return () => {
      cancelled = true
      worker?.terminate()
    }
  }, [layoutSignature])

  if (!layout || layout.signature !== layoutSignature) {
    return (
      <div className="graph-canvas graph-canvas--loading" role="status">
        Calculando layout determinístico…
      </div>
    )
  }

  const positions: Record<string, LayoutPosition> = layout.result.positions
  const flowNodes: ModelNode[] = nodes.map((node) => ({
    id: node.id,
    type: 'model',
    position: positions[node.id] ?? { x: 0, y: 0 },
    data: node.data,
    style: { width: node.width, height: node.height },
    draggable: false,
    selectable: false,
    focusable: true,
    ariaLabel: `${nodeKindLabel(node.data.kind)}: ${node.data.label}${
      node.data.badge ? `, ${node.data.badge}` : ''
    }${node.data.findingBadge ? `, ${node.data.findingBadge}` : ''}`,
  }))
  const flowEdges: ModelEdge[] = layoutEdges
    .filter((edge) => positions[edge.source] && positions[edge.target])
    .map((edge) => {
      const color = edgeColor(edge.data.kind, theme)
      const label = edge.data.findingBadge
        ? `${edge.data.label} · ${edge.data.findingBadge}`
        : edge.data.label
      return {
        id: edge.id,
        source: edge.source,
        target: edge.target,
        label: showEdgeLabels ? label : undefined,
        ariaLabel: label,
        style: {
          stroke: color,
          strokeWidth: 1.8,
          strokeDasharray: edge.data.inferred ? '6 4' : undefined,
        },
        labelStyle: { fill: palette.label, fontSize: 11, fontWeight: 600 },
        labelBgStyle: { fill: palette.labelBg, fillOpacity: 0.95 },
        labelBgPadding: [4, 2] as [number, number],
        labelBgBorderRadius: 4,
        markerEnd: { type: MarkerType.ArrowClosed, color, width: 16, height: 16 },
      }
    })

  return (
    <div className="graph-surface" data-theme={theme}>
      <div className="graph-toolbar">
        <p className="graph-toolbar__summary">
          {nodes.length} {nodes.length === 1 ? 'nó' : 'nós'} · {edges.length}{' '}
          {edges.length === 1 ? 'relação' : 'relações'}
          {!showEdgeLabels && edges.length > 0 ? ' · modo compacto' : ''}
        </p>
        <div className="graph-toolbar__actions">
          {edges.length > 0 ? (
            <button
              type="button"
              className="button button--ghost button--small"
              onClick={() => setLabelsOverride(!showEdgeLabels)}
              aria-pressed={showEdgeLabels}
            >
              {showEdgeLabels ? 'Ocultar rótulos das relações' : 'Mostrar rótulos das relações'}
            </button>
          ) : null}
          <button
            type="button"
            className="button button--ghost button--small"
            onClick={() => setLegendOpen((value) => !value)}
            aria-expanded={legendOpen}
            aria-controls={legendId}
          >
            {legendOpen ? 'Ocultar legenda' : 'Mostrar legenda'}
          </button>
        </div>
      </div>
      {legendOpen ? <GraphLegend id={legendId} theme={theme} /> : null}
      <div className="graph-canvas" role="region" aria-label={ariaLabel ?? 'Mapa do modelo'}>
        <ReactFlow
          nodes={flowNodes}
          edges={flowEdges}
          nodeTypes={nodeTypes}
          onNodeClick={(_event, node) => onNodeClick?.(node.id)}
          fitView
          fitViewOptions={{ padding: 0.2 }}
          minZoom={0.2}
          maxZoom={1.8}
          nodesDraggable={false}
          nodesConnectable={false}
          elementsSelectable={false}
          nodesFocusable
          edgesFocusable={false}
        >
          <Background gap={24} color={palette.grid} />
          <Controls showInteractive={false} />
        </ReactFlow>
      </div>
    </div>
  )
}
