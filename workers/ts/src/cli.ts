#!/usr/bin/env node
import * as fs from 'node:fs'
import * as path from 'node:path'
import { pathToFileURL } from 'node:url'
import { extractFacts } from './extractor.js'

export interface CliIo {
  stdout: (text: string) => void
  stderr: (text: string) => void
}

const DEFAULT_IO: CliIo = {
  stdout: (text) => process.stdout.write(text),
  stderr: (text) => process.stderr.write(text),
}

const USAGE =
  'Uso: mirante-ts-worker --root <snapshot> --output <facts.json>\n' +
  '       mirante-ts-worker --help\n'

interface ParsedArgs {
  root: string
  output: string
}

function parseArgs(argv: string[]): ParsedArgs | 'help' | null {
  if (argv.length === 1 && (argv[0] === '--help' || argv[0] === '-h')) return 'help'
  let root: string | undefined
  let output: string | undefined
  for (let index = 0; index < argv.length; index++) {
    const flag = argv[index]
    if (flag !== '--root' && flag !== '--output') return null
    const value = argv[index + 1]
    if (!value || value.startsWith('--')) return null
    if (flag === '--root') {
      if (root !== undefined) return null
      root = value
    } else {
      if (output !== undefined) return null
      output = value
    }
    index++
  }
  if (!root || !output) return null
  return { root, output }
}

function writeAtomic(outputPath: string, content: string): void {
  const resolved = path.resolve(outputPath)
  const parent = path.dirname(resolved)
  fs.mkdirSync(parent, { recursive: true })
  const temporary = `${resolved}.tmp-${process.pid}`
  try {
    fs.writeFileSync(temporary, content, { encoding: 'utf8' })
    fs.renameSync(temporary, resolved)
  } catch (error) {
    try {
      fs.rmSync(temporary, { force: true })
    } catch {
      // melhor esforço: saída existente permanece intacta
    }
    throw error
  }
}

export function runCli(argv: string[], io: CliIo = DEFAULT_IO): number {
  const args = parseArgs(argv)
  if (args === 'help') {
    io.stdout(USAGE)
    return 0
  }
  if (!args) {
    io.stderr(USAGE)
    return 2
  }
  const root = path.resolve(args.root)
  let isDirectory = false
  try {
    isDirectory = fs.statSync(root).isDirectory()
  } catch {
    isDirectory = false
  }
  if (!isDirectory) {
    io.stderr('Raiz do snapshot inexistente ou inválida\n')
    return 1
  }
  try {
    const facts = extractFacts(root)
    writeAtomic(args.output, `${JSON.stringify(facts, null, 2)}\n`)
    return 0
  } catch {
    io.stderr('Falha ao executar o worker TypeScript\n')
    return 1
  }
}

const entry = process.argv[1]
if (entry && import.meta.url === pathToFileURL(path.resolve(entry)).href) {
  process.exitCode = runCli(process.argv.slice(2))
}
