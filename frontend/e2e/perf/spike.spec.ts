import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

interface BenchResult {
  mode: 'graph' | 'flow'
  ms: number
  nodeCount: number
  edgeCount: number
  targetNodes: number
  targetEdges: number
  stepCount: number
  targetSteps: number
}

const ITERATIONS = 5
const GRAPH_SIZES = [
  { nodes: 150, edges: 300 },
  { nodes: 300, edges: 600 },
  { nodes: 400, edges: 800 },
]

async function measure(page: Page, query: string): Promise<BenchResult> {
  await page.goto(`/perf/index.html?${query}`)
  await page.waitForSelector('body[data-bench-ready="true"]')
  const result = await page.evaluate(() => window.__bench)
  if (!result) throw new Error('Benchmark não publicou resultado')
  return result
}

function percentile(values: number[], p: number): number {
  const sorted = [...values].sort((left, right) => left - right)
  const index = Math.min(sorted.length - 1, Math.ceil((p / 100) * sorted.length) - 1)
  return sorted[Math.max(0, index)]
}

function summarize(label: string, results: BenchResult[], mode: 'graph' | 'flow') {
  const times = results.map((result) => result.ms)
  const summary = {
    label,
    mode,
    iterations: results.length,
    medianMs: percentile(times, 50),
    p95Ms: percentile(times, 95),
    maxMs: Math.max(...times),
    nodes: results[0].nodeCount,
    edges: results[0].edgeCount,
    steps: results[0].stepCount,
  }
  console.log(`PERF_RESULT ${JSON.stringify(summary)}`)
  return summary
}

test('spike de desempenho: grafos nos tetos e fluxo de 256 passos', async ({ page }) => {
  for (const size of GRAPH_SIZES) {
    const results: BenchResult[] = []
    for (let run = 0; run < ITERATIONS; run++) {
      const result = await measure(
        page,
        `mode=graph&nodes=${size.nodes}&edges=${size.edges}&run=${run}`,
      )
      expect(result.mode).toBe('graph')
      expect(result.nodeCount).toBe(size.nodes)
      expect(result.edgeCount).toBe(size.edges)
      results.push(result)
    }
    summarize(`grafo ${size.nodes}/${size.edges}`, results, 'graph')
  }

  const flowResults: BenchResult[] = []
  for (let run = 0; run < ITERATIONS; run++) {
    const result = await measure(
      page,
      `mode=flow&steps=256&flow=bench-flow&run=${run}`,
    )
    expect(result.mode).toBe('flow')
    expect(result.stepCount).toBe(256)
    expect(result.nodeCount).toBe(256)
    flowResults.push(result)
  }
  const flowSummary = summarize('fluxo 256 passos', flowResults, 'flow')
  expect(flowSummary.medianMs).toBeLessThanOrEqual(1000)
})
