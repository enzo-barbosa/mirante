import {
  GRAPH_EDGE_TONES,
  NODE_KIND_LABELS,
  edgeToneColor,
  nodeIcon,
} from '../lib/graphModel'
import type { GraphTheme } from '../lib/graphModel'

const LEGEND_NODE_KINDS = [
  'module',
  'type',
  'function',
  'ui_component',
  'endpoint',
  'table',
  'external_service',
  'unresolved',
] as const

export function GraphLegend({ id, theme }: { id?: string; theme: GraphTheme }) {
  return (
    <section id={id} className="graph-legend" aria-label="Legenda do grafo">
      <div className="graph-legend__group">
        <span className="graph-legend__title">Nós</span>
        <ul className="graph-legend__items">
          {LEGEND_NODE_KINDS.map((kind) => (
            <li key={kind}>
              <span
                className={`graph-legend__swatch graph-legend__swatch--${kind}`}
                aria-hidden="true"
              >
                {nodeIcon(kind)}
              </span>
              {NODE_KIND_LABELS[kind] ?? kind}
            </li>
          ))}
        </ul>
      </div>
      <div className="graph-legend__group">
        <span className="graph-legend__title">Relações</span>
        <ul className="graph-legend__items">
          {GRAPH_EDGE_TONES.map(({ tone, label }) => (
            <li key={tone}>
              <span
                className="graph-legend__line"
                style={{ borderTopColor: edgeToneColor(tone, theme) }}
                aria-hidden="true"
              />
              {label}
            </li>
          ))}
          <li>
            <span
              className="graph-legend__line graph-legend__line--inferred"
              style={{ borderTopColor: edgeToneColor('call', theme) }}
              aria-hidden="true"
            />
            inferida (tracejada)
          </li>
          <li>
            <span className="graph-legend__suffix" aria-hidden="true">
              async
            </span>
            relação assíncrona
          </li>
          <li>
            <span className="graph-legend__badge" aria-hidden="true">
              1 achado
            </span>
            achado determinístico
          </li>
        </ul>
      </div>
    </section>
  )
}
