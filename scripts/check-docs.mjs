#!/usr/bin/env node
// Checagem documental (docs/README.md § Regras da documentação):
// - todo doc em docs/ (exceto adr/ e analises/) tem frontmatter com status, dono, atualizado, revisar_quando;
// - todo link relativo em Markdown (README, AGENTS, docs/, .github/) resolve para um arquivo existente.
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { dirname, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const errors = []
const SKIP_DIRS = new Set(['.git', 'node_modules', 'target', 'dist', 'coverage', '.idea', '.venv'])

function collectMarkdown(dir, out = []) {
  if (!existsSync(dir)) return out
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (entry.isDirectory()) {
      if (!SKIP_DIRS.has(entry.name)) collectMarkdown(join(dir, entry.name), out)
    } else if (entry.isFile() && entry.name.endsWith('.md')) {
      out.push(join(dir, entry.name))
    }
  }
  return out
}

const files = [
  ...['README.md', 'AGENTS.md']
    .map((name) => join(root, name))
    .filter((file) => existsSync(file)),
  ...collectMarkdown(join(root, 'docs')),
  ...collectMarkdown(join(root, '.github')),
].sort()
const rel = (file) => relative(root, file).split(sep).join('/')

const FRONTMATTER = /^---\r?\n([\s\S]*?)\r?\n---\r?\n/
const REQUIRED = ['status', 'dono', 'atualizado', 'revisar_quando']
const STATUS = new Set(['ativo', 'proposta', 'obsoleto'])

function requiresFrontmatter(relPath) {
  return (
    relPath.startsWith('docs/') &&
    !relPath.startsWith('docs/adr/') &&
    !relPath.startsWith('docs/analises/')
  )
}

let linkCount = 0

for (const file of files) {
  const relPath = rel(file)
  const text = readFileSync(file, 'utf8')

  if (requiresFrontmatter(relPath)) {
    const match = text.match(FRONTMATTER)
    if (!match) {
      errors.push(`${relPath}: frontmatter ausente`)
    } else {
      const fields = {}
      for (const line of match[1].split(/\r?\n/)) {
        const idx = line.indexOf(':')
        if (idx > 0) fields[line.slice(0, idx).trim()] = line.slice(idx + 1).trim()
      }
      for (const key of REQUIRED) {
        if (!fields[key]) errors.push(`${relPath}: frontmatter sem '${key}'`)
      }
      if (fields.status && !STATUS.has(fields.status)) {
        errors.push(`${relPath}: status inválido '${fields.status}' (use ativo|proposta|obsoleto)`)
      }
      if (fields.atualizado && !/^\d{4}-\d{2}-\d{2}$/.test(fields.atualizado)) {
        errors.push(`${relPath}: 'atualizado' deve ser YYYY-MM-DD`)
      }
    }
  }

  // Código em bloco não é documentação executável: ignora links dentro de fences.
  const withoutFences = text.replace(/^```[\s\S]*?^```/gm, '')
  const linkRe = /\[[^\]]*\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g
  let match
  while ((match = linkRe.exec(withoutFences)) !== null) {
    let target = match[1].trim()
    if (!target || target.startsWith('#') || /^(https?:|mailto:|tel:)/i.test(target)) continue
    if (target.startsWith('<') && target.endsWith('>')) target = target.slice(1, -1)
    const hash = target.indexOf('#')
    if (hash >= 0) target = target.slice(0, hash)
    if (!target) continue
    linkCount += 1
    const targetPath = target.startsWith('/')
      ? join(root, target)
      : resolve(dirname(file), decodeURIComponent(target))
    if (!existsSync(targetPath)) errors.push(`${relPath}: link quebrado -> ${match[1]}`)
  }
}

if (errors.length > 0) {
  console.error('Falhas de documentação:')
  for (const error of errors) console.error(` - ${error}`)
  process.exit(1)
}

console.log(
  `docs ok — ${files.length} arquivos verificados, ${linkCount} links relativos e frontmatter de docs/ válidos`,
)
