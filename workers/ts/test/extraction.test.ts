import { test } from 'node:test'
import assert from 'node:assert/strict'
import { extractFacts } from '../src/extractor.js'
import { frontendFiles, withSnapshot } from './helpers.js'

test('fallback de tsconfig na raiz funciona e usa módulo derivado sem package.json', () => {
  withSnapshot(
    {
      'tsconfig.json': JSON.stringify({
        compilerOptions: { jsx: 'react-jsx', module: 'ESNext', moduleResolution: 'Bundler' },
        include: ['src'],
      }),
      'src/App.tsx': 'export function App() { return <div>ok</div> }\n',
    },
    (root) => {
      const facts = extractFacts(root)
      assert.equal(facts.nodes.some((node) => node.key === 'ui_component:ts:src/App.tsx#App'), true)
      const moduleNode = facts.nodes.find((node) => node.kind === 'module')
      assert.equal(moduleNode?.key, 'module:frontend:frontend')
      assert.equal(moduleNode?.metadata.derivationSource, 'derived')
      assert.equal(moduleNode?.metadata.path, '.')
      assert.equal(moduleNode?.evidence[0]?.path, 'tsconfig.json')
      assert.equal(moduleNode?.evidence[0]?.sourceType, 'manifest')
    },
  )
})

test('renders acumula evidências de múltiplas ocorrências e ignora componentes externos e funções minúsculas', () => {
  withSnapshot(
    frontendFiles({
      'src/Child.tsx': 'export function Child() { return <span>filho</span> }\n',
      'src/Parent.tsx': `
        import { Link } from 'react-router-dom'
        import { Child } from './Child'
        function renderHelper() { return <Child /> }
        export function Parent({ items }: { items: string[] }) {
          return (
            <section>
              <Child />
              <Child />
              <Link to="/">voltar</Link>
            </section>
          )
        }
      `,
    }),
    (root) => {
      const facts = extractFacts(root)
      const renders = facts.edges.filter((edge) => edge.kind === 'renders')
      assert.equal(renders.length, 1)
      assert.equal(renders[0]?.fromKey, 'ui_component:ts:frontend/src/Parent.tsx#Parent')
      assert.equal(renders[0]?.toKey, 'ui_component:ts:frontend/src/Child.tsx#Child')
      assert.equal(renders[0]?.evidence.length, 2)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#renderHelper')), true)
      const helper = facts.nodes.find((node) => node.key.endsWith('#renderHelper'))
      assert.equal(helper?.kind, 'function')
    },
  )
})

test('extrai rotas JSX e de configuração, rota dinâmica diagnóstica e metadado do primeiro path ordenado', () => {
  withSnapshot(
    frontendFiles({
      'src/Page.tsx': `
        export function Page() { return <main>página</main> }
        export function OtherPage() { return <main>outra</main> }
      `,
      'src/routes.tsx': `
        import { Route } from 'react-router-dom'
        import { Page, OtherPage } from './Page'
        export function Routes() {
          return (
            <Route path="/b" element={<Page />} />
          )
        }
        const router = createBrowserRouter([
          { path: '/a', element: <Page /> },
          { path: '/other', component: OtherPage },
          { path: dynamicPath, element: <Page /> },
        ])
        export { router }
      `,
    }),
    (root) => {
      const facts = extractFacts(root)
      const page = facts.nodes.find((node) => node.key === 'ui_component:ts:frontend/src/Page.tsx#Page')
      assert.equal(page?.metadata.route, '/a')
      const other = facts.nodes.find((node) => node.key === 'ui_component:ts:frontend/src/Page.tsx#OtherPage')
      assert.equal(other?.metadata.route, '/other')
      assert.equal(facts.coverage.metrics.routes, 2)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'ROUTE_PATH_DYNAMIC'))
      // Routes é componente e também renderiza Page via JSX do atributo element
      assert.ok(
        facts.edges.some(
          (edge) =>
            edge.fromKey === 'ui_component:ts:frontend/src/routes.tsx#Routes' &&
            edge.toKey === 'ui_component:ts:frontend/src/Page.tsx#Page',
        ),
      )
    },
  )
})

test('extrai httpCalls de fetch/axios/api com métodos, templates, dinâmicos e fora de função', () => {
  withSnapshot(
    frontendFiles({
      'src/lib/client.ts': `
        import axios from 'axios'
        export const api = axios.create({ baseURL: '' })
        export const apiAlias = api
      `,
      'src/features/Calls.tsx': `
        import axios from 'axios'
        import { api, apiAlias } from '../lib/client'
        export function Calls({ id, method, path }: { id: string; method: string; path: string }) {
          void fetch('/api/items?x=1#frag')
          void fetch(\`/api/items/\${id}/detail\`)
          void fetch('/api/items/' + id, { method: 'PATCH' })
          void fetch('/api/dynamic', { method })
          void fetch(path)
          void axios.get('/api/axios')
          void api.post('/api/api', { id })
          void apiAlias.delete(\`/api/alias/\${id}\`)
          void axios({ url: '/api/config', method: 'PUT' })
          void api('/api/callable')
          return <div>{id}</div>
        }
        void fetch('/api/outside')
      `,
    }),
    (root) => {
      const facts = extractFacts(root)
      const normalized = new Set(
        facts.httpCalls.map((call) => `${call.httpMethod} ${call.url} ${call.urlKind}`),
      )
      assert.ok(normalized.has('GET /api/items literal'))
      assert.ok(normalized.has('GET /api/items/{}/detail template'))
      assert.ok(normalized.has('PATCH /api/items/{} template'))
      assert.ok(normalized.has('REQUEST /api/dynamic literal'))
      assert.ok(normalized.has('GET <dynamic> dynamic'))
      assert.ok(normalized.has('GET /api/axios literal'))
      assert.ok(normalized.has('POST /api/api literal'))
      assert.ok(normalized.has('DELETE /api/alias/{} template'))
      assert.ok(normalized.has('PUT /api/config literal'))
      assert.ok(normalized.has('GET /api/callable literal'))
      assert.equal(normalized.has('GET /api/outside literal'), false)
      assert.equal(facts.httpCalls.length, 10)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'HTTP_CALL_DYNAMIC_URL'))
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'HTTP_CALL_METHOD_DYNAMIC'))
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'HTTP_CALL_OUTSIDE_FUNCTION'))
      assert.equal(facts.coverage.metrics.http_calls, 10)
      assert.equal(facts.coverage.metrics.http_calls_dynamic, 1)
      assert.equal(facts.coverage.metrics.http_calls_template, 3)
      assert.equal(facts.coverage.metrics.http_calls_literal, 6)
    },
  )
})

test('paths internos funcionam e função de topo com sintaxe inválida é diagnosticada e ignorada', () => {
  withSnapshot(
    frontendFiles({
      'src/Broken.tsx': 'export function Broken( { return <div> }\n',
      'src/Good.tsx': 'export function Good() { return <div>ok</div> }\n',
    }),
    (root) => {
      const facts = extractFacts(root)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Good')), true)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Broken')), false)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'FRONTEND_PARSE_ERROR'))
      assert.equal(facts.coverage.metrics.files_discovered, 2)
      assert.equal(facts.coverage.metrics.files_parsed, 1)
    },
  )
})
