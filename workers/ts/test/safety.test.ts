import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { extractFacts } from '../src/extractor.js'
import { defaultTsconfig, frontendFiles, withSnapshot } from './helpers.js'

test('sem tsconfig ou com JSON inválido retorna diagnóstico e fatos vazios', () => {
  withSnapshot({ 'frontend/src/App.tsx': 'export function App() { return <div /> }\n' }, (root) => {
    const facts = extractFacts(root)
    assert.equal(facts.nodes.length, 0)
    assert.equal(facts.diagnostics[0]?.code, 'TSCONFIG_NOT_FOUND')
  })
  withSnapshot({ 'frontend/tsconfig.json': '{ invalid json', 'frontend/src/App.tsx': 'export function App() { return <div /> }\n' }, (root) => {
    const facts = extractFacts(root)
    assert.equal(facts.nodes.length, 0)
    assert.equal(facts.diagnostics[0]?.code, 'TSCONFIG_INVALID')
  })
})

test('extends é ignorado com diagnóstico e paths que escapam do workspace são rejeitados', () => {
  const tsconfig = {
    ...defaultTsconfig(),
    extends: '../../fora/tsconfig.json',
    compilerOptions: {
      ...(defaultTsconfig().compilerOptions as Record<string, unknown>),
      baseUrl: '.',
      paths: {
        '@ok/*': ['src/*'],
        '@evil/*': ['../../outside/*'],
      },
    },
  }
  withSnapshot(
    frontendFiles(
      {
        'src/Child.tsx': 'export function Child() { return <span>filho</span> }\n',
        'src/Parent.tsx': `
          import { Child } from '@ok/Child'
          export function Parent() { return <Child /> }
        `,
        'src/Ignored.ts': 'export function Ignored() { return <div /> }\n',
      },
      { tsconfig },
    ),
    (root) => {
      const facts = extractFacts(root)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'TSCONFIG_EXTENDS_UNSUPPORTED'))
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'TSCONFIG_PATH_ESCAPE'))
      const parent = facts.nodes.find((node) => node.key.endsWith('Parent.tsx#Parent'))
      const child = facts.nodes.find((node) => node.key.endsWith('Child.tsx#Child'))
      assert.ok(parent)
      assert.ok(child)
      assert.ok(
        facts.edges.some(
          (edge) => edge.fromKey === parent?.key && edge.toKey === child?.key,
        ),
      )
    },
  )
})

test('include/exclude e files respeitam o tsconfig', () => {
  withSnapshot(
    frontendFiles(
      {
        'src/Included.tsx': 'export function Included() { return <div /> }\n',
        'src/Excluded.tsx': 'export function Excluded() { return <div /> }\n',
      },
      {
        tsconfig: {
          ...defaultTsconfig(),
          include: ['src'],
          exclude: ['src/Excluded.tsx'],
        },
      },
    ),
    (root) => {
      const facts = extractFacts(root)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Included')), true)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Excluded')), false)
    },
  )
  withSnapshot(
    frontendFiles(
      {
        'src/Only.tsx': 'export function Only() { return <div /> }\n',
        'src/Other.tsx': 'export function Other() { return <div /> }\n',
      },
      {
        tsconfig: {
          compilerOptions: defaultTsconfig().compilerOptions,
          files: ['src/Missing.tsx'],
        },
      },
    ),
    (root) => {
      const facts = extractFacts(root)
      assert.equal(facts.nodes.filter((node) => node.kind === 'ui_component').length, 0)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'FRONTEND_FILE_READ_ERROR'))
    },
  )
  withSnapshot(
    frontendFiles(
      {
        'src/Only.tsx': 'export function Only() { return <div /> }\n',
        'src/Other.tsx': 'export function Other() { return <div /> }\n',
      },
      {
        tsconfig: {
          compilerOptions: defaultTsconfig().compilerOptions,
          files: ['src/Only.tsx'],
        },
      },
    ),
    (root) => {
      const facts = extractFacts(root)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Only')), true)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Other')), false)
    },
  )
})

test('symlinks, arquivos grandes e UTF-8 inválido são ignorados com diagnóstico', () => {
  withSnapshot(
    {
      ...frontendFiles({
        'src/Good.tsx': 'export function Good() { return <div /> }\n',
        'src/Big.tsx': 'export const big = 1\n' + 'x'.repeat(1024 * 1024 + 10),
        'src/Bad.tsx': Buffer.from([0xff, 0xfe, 0x00]),
      }),
      'secret.ts': 'export const leaked = "TOPSECRET-SHOULD-NOT-APPEAR"\n',
    },
    (root) => {
      fs.symlinkSync(
        path.join(root, 'secret.ts'),
        path.join(root, 'frontend', 'src', 'Leak.tsx'),
      )
      const facts = extractFacts(root)
      const serialized = JSON.stringify(facts)
      assert.equal(serialized.includes('TOPSECRET-SHOULD-NOT-APPEAR'), false)
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#Good')), true)
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'FRONTEND_FILE_SYMLINK_IGNORED'))
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'FRONTEND_FILE_TOO_LARGE'))
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'FRONTEND_FILE_READ_ERROR'))
      assert.equal(facts.nodes.some((node) => node.key.includes('Leak')), false)
      assert.equal(facts.nodes.some((node) => node.key.includes('Big')), false)
      assert.equal(facts.nodes.some((node) => node.key.includes('Bad')), false)
    },
  )
})

test('padrões absolutos e compilerOptions inválidos são diagnosticados sem escapar do workspace', () => {
  withSnapshot(
    frontendFiles(
      { 'src/App.tsx': 'export function App() { return <div /> }\n' },
      {
        tsconfig: {
          ...defaultTsconfig(),
          include: ['/etc'],
          compilerOptions: ['not-an-object'],
        },
      },
    ),
    (root) => {
      const facts = extractFacts(root)
      assert.ok(
        facts.diagnostics.some(
          (diagnostic) =>
            diagnostic.code === 'TSCONFIG_INVALID' &&
            diagnostic.message.includes('compilerOptions'),
        ),
      )
      assert.ok(facts.diagnostics.some((diagnostic) => diagnostic.code === 'TSCONFIG_PATH_ESCAPE'))
      assert.equal(facts.nodes.some((node) => node.key.endsWith('#App')), false)
    },
  )
})

test('tsconfig symlink é rejeitado', () => {
  withSnapshot(
    {
      'frontend/real-tsconfig.json': JSON.stringify(defaultTsconfig()),
      'frontend/src/App.tsx': 'export function App() { return <div /> }\n',
    },
    (root) => {
      fs.symlinkSync(
        path.join(root, 'frontend', 'real-tsconfig.json'),
        path.join(root, 'frontend', 'tsconfig.json'),
      )
      const facts = extractFacts(root)
      assert.equal(facts.nodes.length, 0)
      assert.equal(facts.diagnostics[0]?.code, 'TSCONFIG_INVALID')
    },
  )
})
