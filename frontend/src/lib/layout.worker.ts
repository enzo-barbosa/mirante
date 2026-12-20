import { computeElkLayout } from './layout'
import type { LayoutRequest, LayoutResult } from './layout'

interface LayoutWorkerRequest {
  id: number
  request: LayoutRequest
}

interface LayoutWorkerSuccess {
  id: number
  result: LayoutResult
}

interface LayoutWorkerFailure {
  id: number
  error: string
}

const scope = self as unknown as {
  onmessage: ((event: MessageEvent<LayoutWorkerRequest>) => void) | null
  postMessage: (message: LayoutWorkerSuccess | LayoutWorkerFailure) => void
}

scope.onmessage = (event) => {
  const { id, request } = event.data
  computeElkLayout(request)
    .then((result) => scope.postMessage({ id, result }))
    .catch((error: unknown) => {
      scope.postMessage({
        id,
        error: error instanceof Error ? error.message : 'layout_failed',
      })
    })
}
