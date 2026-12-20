import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { runCli } from '../src/cli.js'

interface CapturedIo {
  stdout: string
  stderr: string
}

function execute(argv: string[]): { code: number; io: CapturedIo } {
  const io: CapturedIo = { stdout: '', stderr: '' }
  const code = runCli(argv, {
    stdout: (text) => {
      io.stdout += text
    },
    stderr: (text) => {
      io.stderr += text
    },
  })
  return { code, io }
}

function tempDirectory(): string {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'mirante-ts-cli-test-'))
}

test('help retorna 0 e argumentos inválidos retornam 2', () => {
  const help = execute(['--help'])
  assert.equal(help.code, 0)
  assert.match(help.io.stdout, /Uso: mirante-ts-worker/)
  assert.equal(help.io.stderr, '')

  for (const args of [
    [],
    ['--root'],
    ['--root', 'a', '--output'],
    ['--root', 'a', '--root', 'b', '--output', 'c'],
    ['--unknown', 'x'],
  ]) {
    const result = execute(args)
    assert.equal(result.code, 2)
    assert.match(result.io.stderr, /Uso: mirante-ts-worker/)
  }
})

test('raiz inexistente retorna 1 sem criar saída', () => {
  const directory = tempDirectory()
  try {
    const output = path.join(directory, 'facts.json')
    const result = execute(['--root', path.join(directory, 'missing'), '--output', output])
    assert.equal(result.code, 1)
    assert.match(result.io.stderr, /Raiz/)
    assert.equal(fs.existsSync(output), false)
  } finally {
    fs.rmSync(directory, { recursive: true, force: true })
  }
})

test('execução bem-sucedida grava fatos atômicos e determinísticos', () => {
  const directory = tempDirectory()
  try {
    const first = path.join(directory, 'nested', 'facts-1.json')
    const second = path.join(directory, 'facts-2.json')
    const fixture = path.resolve('fixtures/app-snapshot')
    const run1 = execute(['--root', fixture, '--output', first])
    const run2 = execute(['--root', fixture, '--output', second])
    assert.equal(run1.code, 0)
    assert.equal(run2.code, 0)
    assert.equal(run1.io.stdout, '')
    assert.equal(run1.io.stderr, '')
    assert.equal(fs.readFileSync(first, 'utf8'), fs.readFileSync(second, 'utf8'))
    const parsed = JSON.parse(fs.readFileSync(first, 'utf8')) as {
      workerId: string
      language: string
      httpCalls: unknown[]
    }
    assert.equal(parsed.workerId, 'ts-analyzer')
    assert.equal(parsed.language, 'typescript')
    assert.ok(parsed.httpCalls.length > 0)
    assert.equal(
      fs.readdirSync(directory).some((name) => name.includes('.tmp-')),
      false,
    )
  } finally {
    fs.rmSync(directory, { recursive: true, force: true })
  }
})

test('falha de escrita preserva a saída existente e remove temporário', () => {
  const directory = tempDirectory()
  try {
    const outputDirectory = path.join(directory, 'facts.json')
    fs.mkdirSync(outputDirectory)
    const fixture = path.resolve('fixtures/app-snapshot')
    const result = execute(['--root', fixture, '--output', outputDirectory])
    assert.equal(result.code, 1)
    assert.match(result.io.stderr, /Falha/)
    assert.equal(fs.statSync(outputDirectory).isDirectory(), true)
    assert.equal(
      fs.readdirSync(directory).some((name) => name.includes('.tmp-')),
      false,
    )
  } finally {
    fs.rmSync(directory, { recursive: true, force: true })
  }
})
