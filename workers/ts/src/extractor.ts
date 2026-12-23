import { createHash } from 'node:crypto'
import * as fs from 'node:fs'
import * as path from 'node:path'
import ts from 'typescript'
import {
  FACTS_VERSION,
  LANGUAGE,
  MAX_FRONTEND_FILES,
  MAX_TEXT_FILE_BYTES,
  WORKER_ID,
  WORKER_VERSION,
} from './facts.js'
import type {
  DiagnosticFact,
  EdgeFact,
  EvidenceFact,
  FactsArtifact,
  HttpCallFact,
  NodeFact,
  SourceType,
} from './facts.js'

const IGNORED_DIRECTORIES = new Set([
  'node_modules',
  '.git',
  'dist',
  'build',
  'coverage',
  'out',
  '.next',
  '.turbo',
])
const IGNORED_WORKSPACE_DIRECTORIES = new Set([
  ...IGNORED_DIRECTORIES,
  'data',
  'test',
  'tests',
  '__tests__',
  'fixtures',
  '__fixtures__',
  'e2e',
  'playwright',
])
const HTTP_METHODS: Record<string, string> = {
  get: 'GET',
  post: 'POST',
  put: 'PUT',
  delete: 'DELETE',
  patch: 'PATCH',
}

const PACKAGE_NAME_PATTERN = /^[A-Za-z0-9@._/-]{1,200}$/

type ReadFailure =
  | 'outside'
  | 'symlink'
  | 'not_file'
  | 'too_large'
  | 'read_error'
  | 'invalid_utf8'

type ReadResult = { ok: true; text: string } | { ok: false; reason: ReadFailure }

interface SafeFile {
  abs: string
  workspaceRel: string
  snapshotRel: string
}

interface LoadedConfig {
  workspaceRoot: string
  workspaceSnapshotRel: string
  configPath: string
  configSnapshotRel: string
  configText: string
  options: ts.CompilerOptions
  files?: string[]
  include?: string[]
  exclude?: string[]
  diagnostics: DiagnosticFact[]
}

interface ParsedSource {
  sf: ts.SourceFile
  abs: string
  workspaceRel: string
  snapshotRel: string
}

interface TopLevelDescriptor {
  key: string
  name: string
  nodeKind: 'ui_component' | 'function'
  functionKind: 'hook' | 'function' | null
  nameNode: ts.Node
  functionNode: ts.FunctionLikeDeclaration
  file: ParsedSource
  exported: boolean
  propsType?: string
  declarationNodes: ts.Node[]
}

interface RenderAccumulator {
  fromKey: string
  toKey: string
  evidence: Map<string, EvidenceFact>
}

interface UrlParts {
  kind: 'literal' | 'template' | 'dynamic'
  url: string
}

function compareStrings(left: string, right: string): number {
  return left < right ? -1 : left > right ? 1 : 0
}

function sha256Hex(value: string): string {
  return createHash('sha256').update(value, 'utf8').digest('hex')
}

function toPosix(value: string): string {
  return value.split(path.sep).join('/')
}

function isWithin(parent: string, child: string): boolean {
  return child === parent || isInside(parent, child)
}

function isInside(parent: string, child: string): boolean {
  const relative = path.relative(parent, child)
  return relative !== '' && !relative.startsWith('..') && !path.isAbsolute(relative)
}

function relativePath(parent: string, child: string): string {
  return toPosix(path.relative(parent, child))
}

function existsEntry(candidate: string): boolean {
  try {
    fs.lstatSync(candidate)
    return true
  } catch {
    return false
  }
}

function readTextInside(workspaceRoot: string, filePath: string): ReadResult {
  const resolved = path.resolve(filePath)
  if (!isInsideOrSame(workspaceRoot, resolved)) return { ok: false, reason: 'outside' }
  let stats: fs.Stats
  try {
    stats = fs.lstatSync(resolved)
  } catch {
    return { ok: false, reason: 'read_error' }
  }
  if (stats.isSymbolicLink()) return { ok: false, reason: 'symlink' }
  if (!stats.isFile()) return { ok: false, reason: 'not_file' }
  if (stats.size > MAX_TEXT_FILE_BYTES) return { ok: false, reason: 'too_large' }
  let real: string
  try {
    real = fs.realpathSync(resolved)
  } catch {
    return { ok: false, reason: 'read_error' }
  }
  if (!isInsideOrSame(workspaceRoot, real)) return { ok: false, reason: 'outside' }
  let buffer: Buffer
  try {
    buffer = fs.readFileSync(resolved)
  } catch {
    return { ok: false, reason: 'read_error' }
  }
  try {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(buffer)
    return { ok: true, text }
  } catch {
    return { ok: false, reason: 'invalid_utf8' }
  }
}

function isInsideOrSame(parent: string, child: string): boolean {
  return isWithin(parent, child)
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isTestFile(relativePath: string): boolean {
  const segments = relativePath.split('/')
  if (segments.includes('__tests__') || segments.includes('__mocks__')) return true
  return /\.(test|spec)\.(ts|tsx)$/i.test(relativePath)
}

function isSourceCandidate(relativePath: string): boolean {
  if (!/\.(ts|tsx)$/.test(relativePath)) return false
  if (relativePath.endsWith('.d.ts')) return false
  return !isTestFile(relativePath)
}

function hasIgnoredDirectory(relativePath: string): boolean {
  return relativePath.split('/').some((segment) => IGNORED_DIRECTORIES.has(segment))
}

function safeWalkSourceFiles(
  snapshotRoot: string,
  workspaceRoot: string,
  diagnostics: DiagnosticFact[],
): SafeFile[] {
  const files: SafeFile[] = []
  let exceeded = false
  const walk = (directory: string): void => {
    if (exceeded) return
    let entries: fs.Dirent[]
    try {
      entries = fs.readdirSync(directory, { withFileTypes: true })
    } catch {
      if (directory === workspaceRoot) {
        diagnostics.push({
          code: 'FRONTEND_FILE_READ_ERROR',
          severity: 'warning',
          message: 'Falha ao listar diretório do frontend',
          path: relativePath(snapshotRoot, directory),
        })
      }
      return
    }
    entries.sort((left, right) => compareStrings(left.name, right.name))
    for (const entry of entries) {
      if (exceeded) return
      const abs = path.join(directory, entry.name)
      if (entry.isSymbolicLink()) {
        diagnostics.push({
          code: 'FRONTEND_FILE_SYMLINK_IGNORED',
          severity: 'warning',
          message: 'Symlink ignorado no frontend',
          path: relativePath(snapshotRoot, abs),
        })
        continue
      }
      if (entry.isDirectory()) {
        if (!IGNORED_DIRECTORIES.has(entry.name)) walk(abs)
        continue
      }
      if (!entry.isFile()) continue
      const workspaceRel = relativePath(workspaceRoot, abs)
      if (!isSourceCandidate(workspaceRel)) continue
      files.push({ abs, workspaceRel, snapshotRel: relativePath(snapshotRoot, abs) })
      if (files.length > MAX_FRONTEND_FILES) {
        exceeded = true
        return
      }
    }
  }
  walk(workspaceRoot)
  files.sort((left, right) => compareStrings(left.workspaceRel, right.workspaceRel))
  if (exceeded) {
    files.length = Math.min(files.length, MAX_FRONTEND_FILES)
    diagnostics.push({
      code: 'FRONTEND_FILE_LIMIT_EXCEEDED',
      severity: 'warning',
      message: `Limite de ${MAX_FRONTEND_FILES} arquivos frontend excedido`,
      details: { maxFiles: MAX_FRONTEND_FILES },
    })
  }
  return files
}

function normalizePattern(pattern: string): string {
  let normalized = pattern.trim().replace(/\\/g, '/')
  if (normalized.startsWith('./')) normalized = normalized.slice(2)
  if (normalized.startsWith('/')) normalized = normalized.slice(1)
  return normalized
}

function pathValueEscapes(value: string, baseDir: string, workspaceRoot: string): boolean {
  if (value.startsWith('/') || /^[A-Za-z]:[\\/]/.test(value) || value.includes('\\')) return true
  const probe = value.replace(/\*/g, 'x').replace(/\?/g, 'x')
  const resolved = path.resolve(baseDir, probe)
  return !isInsideOrSame(workspaceRoot, resolved)
}

function patternEscapesWorkspace(pattern: string, workspaceRoot: string): boolean {
  const raw = pattern.trim()
  if (raw === '') return false
  if (raw.startsWith('/') || /^[A-Za-z]:[\\/]/.test(raw) || raw.includes('\\')) return true
  const probe = normalizePattern(raw).replace(/\*/g, 'x').replace(/\?/g, 'x')
  if (path.isAbsolute(probe) || /^[A-Za-z]:/.test(probe)) return true
  const resolved = path.resolve(workspaceRoot, probe)
  return !isInsideOrSame(workspaceRoot, resolved)
}

function patternMatches(relativePathValue: string, rawPattern: string): boolean {
  const pattern = normalizePattern(rawPattern)
  if (pattern === '') return false
  if (!/[*?]/.test(pattern)) {
    if (relativePathValue === pattern) return true
    const prefix = pattern.endsWith('/') ? pattern : `${pattern}/`
    return relativePathValue.startsWith(prefix)
  }
  let regex = '^'
  for (let index = 0; index < pattern.length; index++) {
    const char = pattern[index]
    if (char === '*') {
      if (pattern[index + 1] === '*') {
        while (pattern[index + 1] === '*') index++
        if (pattern[index + 1] === '/') {
          index++
          regex += '(?:.*/)?'
        } else {
          regex += '.*'
        }
      } else {
        regex += '[^/]*'
      }
    } else if (char === '?') {
      regex += '[^/]'
    } else if ('\\^$+.|{}()[]'.includes(char)) {
      regex += `\\${char}`
    } else {
      regex += char
    }
  }
  regex += '$'
  try {
    return new RegExp(regex).test(relativePathValue)
  } catch {
    return false
  }
}

function sanitizePatternList(
  value: unknown,
  diagnostics: DiagnosticFact[],
  configSnapshotRel: string,
  workspaceRoot: string,
): string[] | undefined {
  if (value === undefined) return undefined
  if (!Array.isArray(value)) {
    diagnostics.push({
      code: 'TSCONFIG_INVALID',
      severity: 'warning',
      message: 'Lista de arquivos do tsconfig inválida',
      path: configSnapshotRel,
    })
    return undefined
  }
  const patterns: string[] = []
  for (const item of value) {
    if (typeof item !== 'string' || item.trim() === '') {
      diagnostics.push({
        code: 'TSCONFIG_INVALID',
        severity: 'warning',
        message: 'Padrão inválido no tsconfig',
        path: configSnapshotRel,
      })
      continue
    }
    if (patternEscapesWorkspace(item, workspaceRoot)) {
      diagnostics.push({
        code: 'TSCONFIG_PATH_ESCAPE',
        severity: 'warning',
        message: 'Padrão do tsconfig fora do workspace do frontend ignorado',
        path: configSnapshotRel,
      })
      continue
    }
    patterns.push(item.trim())
  }
  return patterns
}

function discoverWorkspaces(snapshotRoot: string, diagnostics: DiagnosticFact[]): string[] {
  const candidates: string[] = []
  let entriesVisited = 0
  let exceeded = false
  const walk = (directory: string, depth: number): void => {
    if (exceeded) return
    if (depth > 12) return
    let entries: fs.Dirent[]
    try {
      entries = fs.readdirSync(directory, { withFileTypes: true })
    } catch {
      return
    }
    entries.sort((left, right) => compareStrings(left.name, right.name))
    for (const entry of entries) {
      if (exceeded) return
      entriesVisited++
      if (entriesVisited > 20000) {
        exceeded = true
        diagnostics.push({
          code: 'FRONTEND_DISCOVERY_LIMIT_EXCEEDED',
          severity: 'warning',
          message: 'Limite de entradas na descoberta de workspaces frontend excedido',
          details: { maxEntries: 20000 },
        })
        return
      }
      const abs = path.join(directory, entry.name)
      if (entry.isSymbolicLink()) {
        if (entry.name === 'tsconfig.json') candidates.push(directory)
        continue
      }
      if (entry.isDirectory()) {
        if (!IGNORED_WORKSPACE_DIRECTORIES.has(entry.name)) walk(abs, depth + 1)
        continue
      }
      if (entry.isFile() && entry.name === 'tsconfig.json') candidates.push(directory)
    }
  }
  walk(snapshotRoot, 0)
  const sorted = [...new Set(candidates)].sort((left, right) =>
    compareStrings(relativePath(snapshotRoot, left), relativePath(snapshotRoot, right)),
  )
  const leaves = sorted.filter(
    (directory) =>
      !sorted.some((other) => other !== directory && isInside(directory, other)),
  )
  if (leaves.length > 20) {
    diagnostics.push({
      code: 'FRONTEND_WORKSPACE_LIMIT_EXCEEDED',
      severity: 'warning',
      message: 'Limite de workspaces frontend excedido; workspaces extras ignorados',
      details: { maxWorkspaces: 20 },
    })
    return leaves.slice(0, 20)
  }
  return leaves
}

function loadWorkspaceConfig(
  snapshotRoot: string,
  workspaceRoot: string,
): { ok: true; config: LoadedConfig } | { ok: false; diagnostics: DiagnosticFact[] } {
  const configPath = path.join(workspaceRoot, 'tsconfig.json')
  const workspaceSnapshotRel = relativePath(snapshotRoot, workspaceRoot)
  const configSnapshotRel = relativePath(snapshotRoot, configPath)
  const diagnostics: DiagnosticFact[] = []
  const read = readTextInside(workspaceRoot, configPath)
  if (!read.ok) {
    diagnostics.push({
      code: 'TSCONFIG_INVALID',
      severity: 'warning',
      message: 'tsconfig.json inválido ou ilegível',
      path: configSnapshotRel,
    })
    return { ok: false, diagnostics }
  }
  const parsed = ts.parseConfigFileTextToJson(configPath, read.text) as {
    config?: unknown
    error?: ts.Diagnostic
  }
  if (parsed.error || !isPlainObject(parsed.config)) {
    diagnostics.push({
      code: 'TSCONFIG_INVALID',
      severity: 'warning',
      message: 'JSON inválido no tsconfig.json',
      path: configSnapshotRel,
    })
    return { ok: false, diagnostics }
  }
  const raw = { ...parsed.config }
  if (raw.extends !== undefined) {
    diagnostics.push({
      code: 'TSCONFIG_EXTENDS_UNSUPPORTED',
      severity: 'warning',
      message: 'extends não é resolvido no modo source-only e foi ignorado',
      path: configSnapshotRel,
    })
    delete raw.extends
  }
  let rawOptions: Record<string, unknown> = {}
  if (raw.compilerOptions !== undefined) {
    if (isPlainObject(raw.compilerOptions)) {
      rawOptions = { ...raw.compilerOptions }
    } else {
      diagnostics.push({
        code: 'TSCONFIG_INVALID',
        severity: 'warning',
        message: 'compilerOptions inválido no tsconfig.json',
        path: configSnapshotRel,
      })
    }
  }
  delete rawOptions.plugins
  if (typeof rawOptions.baseUrl === 'string') {
    if (pathValueEscapes(rawOptions.baseUrl, workspaceRoot, workspaceRoot)) {
      diagnostics.push({
        code: 'TSCONFIG_PATH_ESCAPE',
        severity: 'warning',
        message: 'baseUrl do tsconfig fora do workspace do frontend ignorado',
        path: configSnapshotRel,
      })
      delete rawOptions.baseUrl
    }
  }
  const baseDir =
    typeof rawOptions.baseUrl === 'string'
      ? path.resolve(workspaceRoot, rawOptions.baseUrl)
      : workspaceRoot
  if (isPlainObject(rawOptions.paths)) {
    const sanitizedPaths: Record<string, string[]> = {}
    for (const key of Object.keys(rawOptions.paths).sort(compareStrings)) {
      const targets = rawOptions.paths[key]
      if (!Array.isArray(targets) || targets.some((item) => typeof item !== 'string')) {
        diagnostics.push({
          code: 'TSCONFIG_INVALID',
          severity: 'warning',
          message: 'Alias de paths inválido no tsconfig',
          path: configSnapshotRel,
        })
        continue
      }
      const validTargets: string[] = []
      for (const target of targets) {
        if (pathValueEscapes(target as string, baseDir, workspaceRoot)) {
          diagnostics.push({
            code: 'TSCONFIG_PATH_ESCAPE',
            severity: 'warning',
            message: 'Alias de paths fora do workspace do frontend ignorado',
            path: configSnapshotRel,
          })
          continue
        }
        validTargets.push(target as string)
      }
      if (validTargets.length > 0) sanitizedPaths[key] = validTargets
    }
    if (Object.keys(sanitizedPaths).length > 0) rawOptions.paths = sanitizedPaths
    else delete rawOptions.paths
  }
  const converted = ts.convertCompilerOptionsFromJson(
    rawOptions,
    workspaceRoot,
    configPath,
  ) as unknown as { options: ts.CompilerOptions; errors: readonly ts.Diagnostic[] }
  for (const error of converted.errors.slice(0, 5)) {
    const message = sanitizeMessage(
      ts.flattenDiagnosticMessageText(error.messageText, ' '),
      160,
    )
    diagnostics.push({
      code: 'TSCONFIG_INVALID',
      severity: 'warning',
      message: `Opção inválida no tsconfig: ${message || 'erro'}`,
      path: configSnapshotRel,
    })
  }
  const options: ts.CompilerOptions = {
    ...converted.options,
    noEmit: true,
    declaration: false,
    declarationMap: false,
    emitDeclarationOnly: false,
    sourceMap: false,
    inlineSourceMap: false,
    composite: false,
    incremental: false,
    tsBuildInfoFile: undefined,
    allowJs: false,
    checkJs: false,
    skipLibCheck: true,
    types: [],
    typeRoots: undefined,
  }
  delete options.plugins
  const files = sanitizePatternList(raw.files, diagnostics, configSnapshotRel, workspaceRoot)
  const include = sanitizePatternList(raw.include, diagnostics, configSnapshotRel, workspaceRoot)
  const exclude = sanitizePatternList(raw.exclude, diagnostics, configSnapshotRel, workspaceRoot)
  return {
    ok: true,
    config: {
      workspaceRoot,
      workspaceSnapshotRel,
      configPath,
      configSnapshotRel,
      configText: read.text,
      options,
      files,
      include,
      exclude,
      diagnostics,
    },
  }
}

function sanitizeMessage(value: string, maxLength: number): string {
  const compact = value.replace(/[\u0000-\u001f\u007f]+/g, ' ').replace(/\s+/g, ' ').trim()
  return compact.length > maxLength ? `${compact.slice(0, maxLength - 1)}…` : compact
}

function emptyFacts(diagnostics: DiagnosticFact[]): FactsArtifact {
  return {
    factsVersion: FACTS_VERSION,
    workerId: WORKER_ID,
    workerVersion: WORKER_VERSION,
    language: LANGUAGE,
    nodes: [],
    edges: [],
    httpCalls: [],
    diagnostics: sortDiagnostics(diagnostics),
    coverage: { metrics: {} },
  }
}

function sortDiagnostics(diagnostics: DiagnosticFact[]): DiagnosticFact[] {
  const byKey = new Map<string, DiagnosticFact>()
  for (const item of diagnostics) {
    const key = [
      item.code,
      item.path ?? '',
      item.startLine ?? 0,
      item.startCol ?? 0,
      item.endLine ?? 0,
      item.endCol ?? 0,
      item.message,
    ].join('|')
    if (!byKey.has(key)) byKey.set(key, item)
  }
  return [...byKey.values()].sort((left, right) => {
    return (
      compareStrings(left.code, right.code) ||
      compareStrings(left.path ?? '', right.path ?? '') ||
      (left.startLine ?? 0) - (right.startLine ?? 0) ||
      (left.startCol ?? 0) - (right.startCol ?? 0) ||
      compareStrings(left.message, right.message)
    )
  })
}

function evidenceKey(evidence: EvidenceFact): string {
  return [
    evidence.path,
    evidence.startLine,
    evidence.startCol,
    evidence.endLine,
    evidence.endCol,
    evidence.sourceType,
    evidence.note ?? '',
  ].join('|')
}

function sortEvidence(evidence: EvidenceFact[]): EvidenceFact[] {
  const byKey = new Map<string, EvidenceFact>()
  for (const item of evidence) {
    const key = evidenceKey(item)
    if (!byKey.has(key)) byKey.set(key, item)
  }
  return [...byKey.values()].sort((left, right) => {
    return (
      compareStrings(left.path, right.path) ||
      left.startLine - right.startLine ||
      left.startCol - right.startCol ||
      left.endLine - right.endLine ||
      left.endCol - right.endCol ||
      compareStrings(left.sourceType, right.sourceType)
    )
  })
}

function evidenceForNode(
  node: ts.Node,
  sourceFile: ts.SourceFile,
  snapshotPath: string,
  sourceType: SourceType = 'code',
): EvidenceFact {
  const start = node.getStart(sourceFile, false)
  const end = Math.max(start + 1, node.getEnd())
  const startPosition = sourceFile.getLineAndCharacterOfPosition(start)
  const lastPosition = sourceFile.getLineAndCharacterOfPosition(Math.max(start, end - 1))
  return {
    path: snapshotPath,
    startLine: startPosition.line + 1,
    startCol: startPosition.character + 1,
    endLine: lastPosition.line + 1,
    endCol: lastPosition.character + 1,
    sourceType,
  }
}

function isNestedFunctionLike(node: ts.Node): boolean {
  return (
    ts.isFunctionDeclaration(node) ||
    ts.isFunctionExpression(node) ||
    ts.isArrowFunction(node) ||
    ts.isMethodDeclaration(node) ||
    ts.isGetAccessorDeclaration(node) ||
    ts.isSetAccessorDeclaration(node) ||
    ts.isConstructorDeclaration(node)
  )
}

function expressionContainsJsx(expression: ts.Node): boolean {
  if (
    ts.isJsxElement(expression) ||
    ts.isJsxSelfClosingElement(expression) ||
    ts.isJsxFragment(expression)
  ) {
    return true
  }
  if (isNestedFunctionLike(expression)) return false
  let found = false
  ts.forEachChild(expression, (child) => {
    if (found) return
    if (expressionContainsJsx(child)) found = true
  })
  return found
}

function functionReturnsJsx(node: ts.FunctionLikeDeclaration): boolean {
  const body = node.body
  if (!body) return false
  if (!ts.isBlock(body)) return expressionContainsJsx(body)
  let found = false
  const visit = (child: ts.Node): void => {
    if (found) return
    if (isNestedFunctionLike(child)) return
    if (ts.isReturnStatement(child) && child.expression && expressionContainsJsx(child.expression)) {
      found = true
      return
    }
    ts.forEachChild(child, visit)
  }
  ts.forEachChild(body, visit)
  return found
}

function hasExportModifier(node: ts.Node): boolean {
  const modifiers = ts.canHaveModifiers(node) ? ts.getModifiers(node) : undefined
  return Boolean(
    modifiers?.some(
      (modifier) =>
        modifier.kind === ts.SyntaxKind.ExportKeyword ||
        modifier.kind === ts.SyntaxKind.DefaultKeyword,
    ),
  )
}

function firstParameterPropsType(node: ts.FunctionLikeDeclaration, sourceFile: ts.SourceFile): string | undefined {
  const parameter = node.parameters[0]
  if (!parameter?.type) return undefined
  const text = parameter.type.getText(sourceFile).replace(/\s+/g, ' ').trim()
  if (!text || text.length > 120) return undefined
  return text
}

function collectTopLevelDescriptors(
  parsed: ParsedSource,
  diagnostics: DiagnosticFact[],
  componentKeys: Set<string>,
): TopLevelDescriptor[] {
  const result: TopLevelDescriptor[] = []
  const { sf, snapshotRel } = parsed
  const addDescriptor = (
    nameNode: ts.Identifier,
    functionNode: ts.FunctionLikeDeclaration,
    declarationNodes: ts.Node[],
    exported: boolean,
  ): void => {
    const name = nameNode.text
    const isHook = /^use[A-Z]/.test(name)
    const isComponent = !isHook && /^[A-Z]/.test(name) && functionReturnsJsx(functionNode)
    const nodeKind: 'ui_component' | 'function' = isComponent ? 'ui_component' : 'function'
    const key = `${nodeKind}:ts:${snapshotRel}#${name}`
    const existing = result.some((item) => item.key === key)
    if (existing) {
      diagnostics.push({
        code: 'FRONTEND_DECLARATION_DUPLICATED',
        severity: 'warning',
        message: 'Declaração duplicada no mesmo arquivo ignorada',
        path: snapshotRel,
        ...positionSpan(nameNode, sf, snapshotRel),
      })
      return
    }
    if (isComponent) componentKeys.add(key)
    result.push({
      key,
      name,
      nodeKind,
      functionKind: isComponent ? null : isHook ? 'hook' : 'function',
      nameNode,
      functionNode,
      file: parsed,
      exported,
      propsType: isComponent ? firstParameterPropsType(functionNode, sf) : undefined,
      declarationNodes,
    })
  }
  for (const statement of sf.statements) {
    if (ts.isFunctionDeclaration(statement) && statement.name && statement.body) {
      addDescriptor(statement.name, statement, [statement, statement.name], hasExportModifier(statement))
      continue
    }
    if (ts.isVariableStatement(statement)) {
      const exported = hasExportModifier(statement)
      for (const declaration of statement.declarationList.declarations) {
        if (!ts.isIdentifier(declaration.name)) continue
        const initializer = declaration.initializer
        if (
          !initializer ||
          (!ts.isArrowFunction(initializer) && !ts.isFunctionExpression(initializer))
        ) {
          continue
        }
        addDescriptor(declaration.name, initializer, [declaration, declaration.name, initializer], exported)
      }
    }
  }
  return result
}

function positionSpan(
  node: ts.Node,
  sf: ts.SourceFile,
  snapshotRel: string,
): Pick<DiagnosticFact, 'startLine' | 'startCol' | 'endLine' | 'endCol'> {
  const span = evidenceForNode(node, sf, snapshotRel)
  return {
    startLine: span.startLine,
    startCol: span.startCol,
    endLine: span.endLine,
    endCol: span.endCol,
  }
}

function unwrapExpression(expression: ts.Expression): ts.Expression {
  let current = expression
  while (
    ts.isParenthesizedExpression(current) ||
    ts.isAsExpression(current) ||
    ts.isNonNullExpression(current) ||
    ts.isSatisfiesExpression(current) ||
    ts.isTypeAssertionExpression(current)
  ) {
    current = current.expression
  }
  return current
}

function normalizeUrl(raw: string): string {
  let value = raw.trim()
  const queryIndex = value.indexOf('?')
  if (queryIndex >= 0) value = value.slice(0, queryIndex)
  const hashIndex = value.indexOf('#')
  if (hashIndex >= 0) value = value.slice(0, hashIndex)
  if (value === '') return ''
  const hasScheme = /^[A-Za-z][A-Za-z0-9+.-]*:\/\//.test(value)
  if (!hasScheme) {
    if (!value.startsWith('/')) value = `/${value}`
    value = value.replace(/\/{2,}/g, '/')
  }
  return value
}

type UrlPart = { literal: string } | { dynamic: true }

function collectUrlParts(expression: ts.Expression): UrlPart[] | null {
  const current = unwrapExpression(expression)
  if (ts.isStringLiteral(current) || ts.isNoSubstitutionTemplateLiteral(current)) {
    return [{ literal: current.text }]
  }
  if (ts.isTemplateExpression(current)) {
    const parts: UrlPart[] = []
    if (current.head.text) parts.push({ literal: current.head.text })
    for (const span of current.templateSpans) {
      const expressionParts = collectUrlParts(span.expression)
      if (expressionParts) parts.push(...expressionParts)
      else parts.push({ dynamic: true })
      if (span.literal.text) parts.push({ literal: span.literal.text })
    }
    return parts
  }
  if (ts.isBinaryExpression(current) && current.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = collectUrlParts(current.left)
    const right = collectUrlParts(current.right)
    const parts: UrlPart[] = []
    if (left) parts.push(...left)
    else parts.push({ dynamic: true })
    if (right) parts.push(...right)
    else parts.push({ dynamic: true })
    return parts
  }
  return null
}

function extractUrl(expression: ts.Expression | undefined): UrlParts {
  if (!expression) return { kind: 'dynamic', url: '<dynamic>' }
  const parts = collectUrlParts(expression)
  if (!parts) return { kind: 'dynamic', url: '<dynamic>' }
  const hadDynamic = parts.some((part) => 'dynamic' in part)
  const raw = parts
    .map((part) => ('dynamic' in part ? '{}' : part.literal))
    .join('')
  const normalized = normalizeUrl(raw)
  if (normalized === '') return { kind: 'dynamic', url: '<dynamic>' }
  if (hadDynamic && hasOnlyPlaceholders(normalized)) return { kind: 'dynamic', url: '<dynamic>' }
  return { kind: hadDynamic ? 'template' : 'literal', url: normalized }
}

function hasOnlyPlaceholders(value: string): boolean {
  return value.replace(/\{\}/g, '').replace(/[^A-Za-z0-9/._@:-]/g, '') === ''
}

function findProperty(
  object: ts.ObjectLiteralExpression,
  name: string,
): ts.Expression | undefined {
  for (const property of object.properties) {
    if (!ts.isPropertyAssignment(property) && !ts.isShorthandPropertyAssignment(property)) continue
    const propertyName = property.name
    let key: string | undefined
    if (ts.isIdentifier(propertyName) || ts.isStringLiteral(propertyName)) key = propertyName.text
    if (key === name) {
      return ts.isPropertyAssignment(property) ? property.initializer : property.name
    }
  }
  return undefined
}

function normalizeHttpMethod(value: string): string | null {
  const upper = value.trim().toUpperCase()
  return ['GET', 'POST', 'PUT', 'DELETE', 'PATCH'].includes(upper) ? upper : null
}

function extractMethodFromOptions(
  expression: ts.Expression | undefined,
  defaultMethod: string,
  diagnostics: DiagnosticFact[],
  call: ts.CallExpression,
  sf: ts.SourceFile,
  snapshotRel: string,
): string {
  if (!expression) return defaultMethod
  const current = unwrapExpression(expression)
  if (!ts.isObjectLiteralExpression(current)) {
    diagnostics.push({
      code: 'HTTP_CALL_METHOD_DYNAMIC',
      severity: 'warning',
      message: 'Opções de chamada HTTP não literais; método marcado como REQUEST',
      path: snapshotRel,
      ...positionSpan(call, sf, snapshotRel),
    })
    return 'REQUEST'
  }
  const methodExpression = findProperty(current, 'method')
  if (!methodExpression) return defaultMethod
  const unwrapped = unwrapExpression(methodExpression)
  if (ts.isStringLiteral(unwrapped) || ts.isNoSubstitutionTemplateLiteral(unwrapped)) {
    const method = normalizeHttpMethod(unwrapped.text)
    if (method) return method
  }
  diagnostics.push({
    code: 'HTTP_CALL_METHOD_DYNAMIC',
    severity: 'warning',
    message: 'Método HTTP não resolvido estaticamente; marcado como REQUEST',
    path: snapshotRel,
    ...positionSpan(call, sf, snapshotRel),
  })
  return 'REQUEST'
}

function importDeclarationOf(node: ts.Node): ts.ImportDeclaration | null {
  let current: ts.Node | undefined = node
  while (current) {
    if (ts.isImportDeclaration(current)) return current
    if (ts.isSourceFile(current)) return null
    current = current.parent
  }
  return null
}

function isImportFromAxios(declaration: ts.Declaration): boolean {
  if (
    !ts.isImportClause(declaration) &&
    !ts.isImportSpecifier(declaration) &&
    !ts.isNamespaceImport(declaration) &&
    !ts.isImportEqualsDeclaration(declaration)
  ) {
    return false
  }
  const importDeclaration = importDeclarationOf(declaration)
  if (!importDeclaration || !ts.isStringLiteral(importDeclaration.moduleSpecifier)) return false
  return importDeclaration.moduleSpecifier.text === 'axios'
}

function isAxiosCreateCall(expression: ts.Expression, checker: ts.TypeChecker, visited: Set<ts.Symbol>): boolean {
  const current = unwrapExpression(expression)
  if (!ts.isCallExpression(current)) return false
  const callee = unwrapExpression(current.expression)
  if (!ts.isPropertyAccessExpression(callee) || callee.name.text !== 'create') return false
  return isHttpClientExpression(callee.expression, checker, visited)
}

function isHttpClientExpression(
  expression: ts.Expression,
  checker: ts.TypeChecker,
  visited: Set<ts.Symbol> = new Set(),
): boolean {
  const current = unwrapExpression(expression)
  if (!ts.isIdentifier(current)) return false
  const symbol = checker.getSymbolAtLocation(current)
  if (!symbol) return current.text === 'axios' || current.text === 'api'
  const symbols: ts.Symbol[] = [symbol]
  if ((symbol.flags & ts.SymbolFlags.Alias) !== 0) {
    try {
      const aliased = checker.getAliasedSymbol(symbol)
      if (aliased && aliased !== symbol) symbols.push(aliased)
    } catch {
      // símbolo de módulo externo não resolvido no modo source-only
    }
  }
  for (const candidate of symbols) {
    if (visited.has(candidate)) continue
    visited.add(candidate)
    for (const declaration of candidate.getDeclarations() ?? []) {
      if (isImportFromAxios(declaration)) return true
      if (ts.isVariableDeclaration(declaration) && declaration.initializer) {
        if (isAxiosCreateCall(declaration.initializer, checker, visited)) return true
        const initializer = unwrapExpression(declaration.initializer)
        if (ts.isIdentifier(initializer) && isHttpClientExpression(initializer, checker, visited)) {
          return true
        }
      }
    }
  }
  return false
}

function resolveComponentKey(node: ts.Node, checker: ts.TypeChecker, componentByDecl: Map<ts.Node, string>): string | null {
  const symbol = checker.getSymbolAtLocation(node)
  if (!symbol) return null
  const symbols: ts.Symbol[] = [symbol]
  if ((symbol.flags & ts.SymbolFlags.Alias) !== 0) {
    try {
      const aliased = checker.getAliasedSymbol(symbol)
      if (aliased && aliased !== symbol) symbols.push(aliased)
    } catch {
      // import externo/não resolvido
    }
  }
  for (const candidate of symbols) {
    for (const declaration of candidate.getDeclarations() ?? []) {
      const key = componentByDecl.get(declaration)
      if (key) return key
    }
  }
  return null
}

function componentFromElementExpression(
  expression: ts.Expression,
  checker: ts.TypeChecker,
  componentByDecl: Map<ts.Node, string>,
): string | null {
  const current = unwrapExpression(expression)
  if (ts.isJsxElement(current)) {
    return resolveComponentKey(current.openingElement.tagName, checker, componentByDecl)
  }
  if (ts.isJsxSelfClosingElement(current)) {
    return resolveComponentKey(current.tagName, checker, componentByDecl)
  }
  if (ts.isIdentifier(current) || ts.isPropertyAccessExpression(current)) {
    return resolveComponentKey(current, checker, componentByDecl)
  }
  return null
}

function routeObjectCallContext(ancestors: ts.Node[]): boolean {
  for (let index = ancestors.length - 1; index >= 0; index--) {
    const ancestor = ancestors[index]
    if (ts.isCallExpression(ancestor)) {
      const calleeText = ancestor.expression.getText().trim()
      return /(?:createBrowserRouter|createHashRouter|createMemoryRouter|useRoutes)$/.test(calleeText)
    }
    if (ts.isFunctionLike(ancestor)) return false
  }
  return false
}

function extractRoutes(
  parsed: ParsedSource,
  checker: ts.TypeChecker,
  componentByDecl: Map<ts.Node, string>,
  routesByComponent: Map<string, Set<string>>,
  diagnostics: DiagnosticFact[],
): void {
  const { sf, snapshotRel } = parsed
  const recordRoute = (
    componentKey: string | null,
    pathExpression: ts.Expression | undefined,
    diagnosticNode: ts.Node,
  ): void => {
    if (!pathExpression) return
    const current = unwrapExpression(pathExpression)
    if (ts.isStringLiteral(current) || ts.isNoSubstitutionTemplateLiteral(current)) {
      if (!componentKey) return
      const value = current.text.trim()
      if (!value.startsWith('/')) return
      const routes = routesByComponent.get(componentKey) ?? new Set<string>()
      routes.add(value)
      routesByComponent.set(componentKey, routes)
      return
    }
    if (!componentKey) return
    diagnostics.push({
      code: 'ROUTE_PATH_DYNAMIC',
      severity: 'warning',
      message: 'Rota com path dinâmico não registrada no metadado do componente',
      path: snapshotRel,
      ...positionSpan(diagnosticNode, sf, snapshotRel),
    })
  }

  const visit = (node: ts.Node, ancestors: ts.Node[]): void => {
    if (ts.isJsxSelfClosingElement(node) || ts.isJsxOpeningElement(node)) {
      const tagText = node.tagName.getText(sf)
      if (tagText === 'Route' || tagText.endsWith('.Route')) {
        let pathExpression: ts.Expression | undefined
        let componentKey: string | null = null
        let pathAttribute: ts.JsxAttribute | undefined
        for (const attribute of node.attributes.properties) {
          if (!ts.isJsxAttribute(attribute)) continue
          const attributeName = attribute.name.getText(sf)
          const initializer = attribute.initializer
          if (attributeName === 'path') {
            pathAttribute = attribute
            if (initializer && ts.isStringLiteral(initializer)) {
              pathExpression = initializer
            } else if (initializer && ts.isJsxExpression(initializer) && initializer.expression) {
              pathExpression = initializer.expression
            }
          } else if (attributeName === 'element' && initializer && ts.isJsxExpression(initializer) && initializer.expression) {
            componentKey ??= componentFromElementExpression(initializer.expression, checker, componentByDecl)
          } else if (attributeName === 'component' && initializer && ts.isJsxExpression(initializer) && initializer.expression) {
            componentKey ??= componentFromElementExpression(initializer.expression, checker, componentByDecl)
          }
        }
        if (pathAttribute && (componentKey || pathExpression)) {
          recordRoute(componentKey, pathExpression, pathAttribute)
        }
      }
    }
    if (ts.isObjectLiteralExpression(node) && routeObjectCallContext(ancestors)) {
      const pathExpression = findProperty(node, 'path')
      let componentKey: string | null = null
      const elementExpression = findProperty(node, 'element')
      if (elementExpression) {
        const current = unwrapExpression(elementExpression)
        if (
          ts.isJsxElement(current) ||
          ts.isJsxSelfClosingElement(current) ||
          ts.isIdentifier(current) ||
          ts.isPropertyAccessExpression(current)
        ) {
          componentKey = componentFromElementExpression(current, checker, componentByDecl)
        } else if (
          ts.isArrowFunction(current) ||
          ts.isFunctionExpression(current)
        ) {
          const body = current.body
          if (body && !ts.isBlock(body)) {
            componentKey = componentFromElementExpression(body, checker, componentByDecl)
          }
        }
      }
      const componentExpression = findProperty(node, 'Component') ?? findProperty(node, 'component')
      if (!componentKey && componentExpression) {
        componentKey = componentFromElementExpression(componentExpression, checker, componentByDecl)
      }
      if (pathExpression) recordRoute(componentKey, pathExpression, pathExpression)
    }
    const nextAncestors = [...ancestors, node]
    ts.forEachChild(node, (child) => visit(child, nextAncestors))
  }
  visit(sf, [])
}

function extractHttpCallsAndRenders(
  parsed: ParsedSource,
  checker: ts.TypeChecker,
  ownerByFunctionNode: Map<ts.Node, string>,
  componentByDecl: Map<ts.Node, string>,
  componentKeys: Set<string>,
  renderPairs: Map<string, RenderAccumulator>,
  httpCalls: HttpCallFact[],
  diagnostics: DiagnosticFact[],
): void {
  const { sf, snapshotRel } = parsed
  const addRender = (fromKey: string, toKey: string, tagNode: ts.Node): void => {
    const pairKey = `${fromKey}|${toKey}`
    const accumulator =
      renderPairs.get(pairKey) ?? { fromKey, toKey, evidence: new Map<string, EvidenceFact>() }
    const evidence = evidenceForNode(tagNode, sf, snapshotRel)
    accumulator.evidence.set(evidenceKey(evidence), evidence)
    renderPairs.set(pairKey, accumulator)
  }

  const processCall = (call: ts.CallExpression, ownerKey: string | null): void => {
    const callee = unwrapExpression(call.expression)
    let kind: 'fetch' | 'client-method' | 'client-call' | null = null
    let fixedMethod: string | null = null
    if (ts.isIdentifier(callee) && callee.text === 'fetch') {
      kind = 'fetch'
    } else if (
      ts.isPropertyAccessExpression(callee) &&
      ts.isIdentifier(callee.expression) &&
      (callee.expression.text === 'window' || callee.expression.text === 'globalThis') &&
      callee.name.text === 'fetch'
    ) {
      kind = 'fetch'
    } else if (ts.isPropertyAccessExpression(callee)) {
      const methodName = callee.name.text.toLowerCase()
      if (HTTP_METHODS[methodName] && isHttpClientExpression(callee.expression, checker)) {
        kind = 'client-method'
        fixedMethod = HTTP_METHODS[methodName]
      }
    } else if (
      (ts.isIdentifier(callee) || ts.isPropertyAccessExpression(callee)) &&
      isHttpClientExpression(callee, checker)
    ) {
      kind = 'client-call'
    }
    if (!kind) return
    if (!ownerKey) {
      diagnostics.push({
        code: 'HTTP_CALL_OUTSIDE_FUNCTION',
        severity: 'warning',
        message: 'Chamada HTTP fora de componente/função nomeada foi ignorada',
        path: snapshotRel,
        ...positionSpan(call, sf, snapshotRel),
      })
      return
    }
    const args = call.arguments
    let urlExpression: ts.Expression | undefined = args[0]
    let method = fixedMethod ?? 'GET'
    if (kind === 'fetch') {
      method = extractMethodFromOptions(args[1], 'GET', diagnostics, call, sf, snapshotRel)
    } else if (kind === 'client-method') {
      method = fixedMethod ?? 'GET'
      urlExpression = args[0]
    } else {
      const first = args[0] ? unwrapExpression(args[0]) : undefined
      if (first && ts.isObjectLiteralExpression(first)) {
        urlExpression = findProperty(first, 'url')
        method = extractMethodFromOptions(first, 'GET', diagnostics, call, sf, snapshotRel)
      } else {
        urlExpression = args[0]
        method = extractMethodFromOptions(args[1], 'GET', diagnostics, call, sf, snapshotRel)
      }
    }
    const url = extractUrl(urlExpression)
    if (url.kind === 'dynamic') {
      diagnostics.push({
        code: 'HTTP_CALL_DYNAMIC_URL',
        severity: 'warning',
        message: 'Chamada HTTP com URL dinâmica não normalizável',
        path: snapshotRel,
        ...positionSpan(call, sf, snapshotRel),
      })
    }
    httpCalls.push({
      callerKey: ownerKey,
      httpMethod: method,
      url: url.url,
      urlKind: url.kind,
      evidence: [evidenceForNode(call, sf, snapshotRel)],
    })
  }

  const visit = (node: ts.Node, currentOwner: string | null): void => {
    const owner = ownerByFunctionNode.get(node) ?? currentOwner
    if (ts.isJsxSelfClosingElement(node) || ts.isJsxOpeningElement(node)) {
      const targetKey = resolveComponentKey(node.tagName, checker, componentByDecl)
      if (targetKey && owner && componentKeys.has(owner)) {
        addRender(owner, targetKey, node.tagName)
      }
    }
    if (ts.isCallExpression(node)) {
      processCall(node, owner)
    }
    ts.forEachChild(node, (child) => visit(child, owner))
  }
  visit(sf, null)
}

function moduleInfo(
  snapshotRoot: string,
  config: LoadedConfig,
  usedModuleKeys: Set<string>,
): { node: NodeFact; key: string } {
  const packagePath = path.join(config.workspaceRoot, 'package.json')
  let packageName: string | null = null
  let evidence: EvidenceFact | null = null
  const packageRead = readTextInside(config.workspaceRoot, packagePath)
  if (packageRead.ok) {
    try {
      const parsed = JSON.parse(packageRead.text) as unknown
      if (isPlainObject(parsed) && typeof parsed.name === 'string' && PACKAGE_NAME_PATTERN.test(parsed.name)) {
        packageName = parsed.name
      }
    } catch {
      packageName = null
    }
    const lines = packageRead.text.split(/\r?\n/)
    const nameLineIndex = lines.findIndex((line) => /^\s*"name"\s*:/.test(line))
    const lineIndex = nameLineIndex >= 0 ? nameLineIndex : 0
    const line = lines[lineIndex] ?? ''
    evidence = {
      path: relativePath(snapshotRoot, packagePath),
      startLine: lineIndex + 1,
      startCol: 1,
      endLine: lineIndex + 1,
      endCol: Math.max(1, line.length),
      sourceType: 'manifest',
    }
  }
  const fallbackName = packageName ?? 'frontend'
  if (!evidence) {
    const lines = config.configText.split(/\r?\n/)
    const line = lines[0] ?? ''
    evidence = {
      path: config.configSnapshotRel,
      startLine: 1,
      startCol: 1,
      endLine: 1,
      endCol: Math.max(1, line.length),
      sourceType: 'manifest',
    }
  }
  let key = `module:frontend:${fallbackName}`
  if (usedModuleKeys.has(key)) {
    const suffix = sha256Hex(config.workspaceSnapshotRel || '.').slice(0, 8)
    key = `${key}:${suffix}`
  }
  usedModuleKeys.add(key)
  const metadata: Record<string, unknown> = {
    name: fallbackName,
    path: config.workspaceSnapshotRel === '' ? '.' : config.workspaceSnapshotRel,
    derivationSource: packageName ? 'frontend_package' : 'derived',
  }
  return {
    key,
    node: {
      key,
      kind: 'module',
      name: fallbackName,
      qualifiedName: fallbackName,
      language: LANGUAGE,
      derivation: 'direct',
      metadata,
      evidence: [evidence],
    },
  }
}

function makeCompilerHost(
  config: LoadedConfig,
  validFiles: Map<string, string>,
): ts.CompilerHost {
  const { workspaceRoot, options } = config
  const baseHost = ts.createCompilerHost(options, true)
  const libDir = path.dirname(ts.getDefaultLibFilePath(options))
  const resolveName = (fileName: string): string =>
    path.isAbsolute(fileName) ? path.resolve(fileName) : path.resolve(workspaceRoot, fileName)

  const workspaceRelIfAllowed = (resolved: string): string | null => {
    if (!isInsideOrSame(workspaceRoot, resolved)) return null
    const relative = relativePath(workspaceRoot, resolved)
    if (relative !== '' && hasIgnoredDirectory(relative)) return null
    return relative
  }

  const host: ts.CompilerHost = {
    ...baseHost,
    getCurrentDirectory: () => workspaceRoot,
    getSourceFile: (fileName, languageVersion, onError, shouldCreateNewSourceFile) => {
      const resolved = resolveName(fileName)
      if (isInsideOrSame(libDir, resolved)) {
        return baseHost.getSourceFile(resolved, languageVersion, onError, shouldCreateNewSourceFile)
      }
      const text = validFiles.get(resolved)
      if (text === undefined) return undefined
      const scriptKind = resolved.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS
      return ts.createSourceFile(fileName, text, languageVersion, true, scriptKind)
    },
    fileExists: (fileName) => {
      const resolved = resolveName(fileName)
      if (isInsideOrSame(libDir, resolved)) return baseHost.fileExists(resolved)
      return validFiles.has(resolved)
    },
    readFile: (fileName) => {
      const resolved = resolveName(fileName)
      if (isInsideOrSame(libDir, resolved)) return baseHost.readFile(resolved)
      return validFiles.get(resolved)
    },
    directoryExists: (directoryName) => {
      const resolved = resolveName(directoryName)
      if (isInsideOrSame(libDir, resolved)) return baseHost.directoryExists?.(resolved) ?? false
      const relative = workspaceRelIfAllowed(resolved)
      if (relative === null) return false
      try {
        const stats = fs.lstatSync(resolved)
        return stats.isDirectory() && !stats.isSymbolicLink()
      } catch {
        return false
      }
    },
    getDirectories: (directoryName) => {
      const resolved = resolveName(directoryName)
      if (isInsideOrSame(libDir, resolved)) return baseHost.getDirectories?.(resolved) ?? []
      return []
    },
    realpath: (fileName) => {
      const resolved = resolveName(fileName)
      if (isInsideOrSame(libDir, resolved)) return baseHost.realpath?.(resolved) ?? resolved
      if (workspaceRelIfAllowed(resolved) === null) return resolved
      try {
        const real = fs.realpathSync(resolved)
        return isInsideOrSame(workspaceRoot, real) ? real : resolved
      } catch {
        return resolved
      }
    },
    useCaseSensitiveFileNames: () => true,
    getCanonicalFileName: (fileName) => fileName,
    getNewLine: () => '\n',
    writeFile: () => {},
    getDefaultLibFileName: (compilerOptions) => baseHost.getDefaultLibFileName(compilerOptions),
  }
  return host
}

function factsResult(
  moduleNode: NodeFact,
  descriptors: TopLevelDescriptor[],
  routesByComponent: Map<string, Set<string>>,
  renderPairs: Map<string, RenderAccumulator>,
  httpCalls: HttpCallFact[],
  diagnostics: DiagnosticFact[],
  metrics: Record<string, number>,
): FactsArtifact {
  const nodes: NodeFact[] = [moduleNode]
  for (const descriptor of descriptors) {
    const metadata: Record<string, unknown> =
      descriptor.nodeKind === 'ui_component'
        ? {
            path: descriptor.file.snapshotRel,
            exportName: descriptor.name,
            ...(descriptor.propsType ? { propsType: descriptor.propsType } : {}),
          }
        : {
            kind: descriptor.functionKind ?? 'function',
            path: descriptor.file.snapshotRel,
          }
    if (descriptor.nodeKind === 'ui_component') {
      const routes = [...(routesByComponent.get(descriptor.key) ?? new Set<string>())].sort(compareStrings)
      if (routes.length > 0) metadata.route = routes[0]
    }
    nodes.push({
      key: descriptor.key,
      kind: descriptor.nodeKind,
      name: descriptor.name,
      qualifiedName: `${descriptor.file.snapshotRel}#${descriptor.name}`,
      language: LANGUAGE,
      moduleKey: moduleNode.key,
      derivation: 'direct',
      metadata,
      evidence: [evidenceForNode(descriptor.nameNode, descriptor.file.sf, descriptor.file.snapshotRel)],
    })
  }
  nodes.sort((left, right) => compareStrings(left.key, right.key))

  const edges: EdgeFact[] = [...renderPairs.values()]
    .map((pair) => ({
      key: `edge:renders:${sha256Hex(`${pair.fromKey}\n${pair.toKey}\nrenders\n`).slice(0, 24)}`,
      kind: 'renders',
      fromKey: pair.fromKey,
      toKey: pair.toKey,
      discriminator: '',
      derivation: 'resolved',
      attributes: {},
      evidence: sortEvidence([...pair.evidence.values()]),
    }))
    .sort((left, right) => compareStrings(left.key, right.key))

  httpCalls.sort((left, right) => {
    const leftEvidence = left.evidence[0]
    const rightEvidence = right.evidence[0]
    return (
      compareStrings(left.callerKey, right.callerKey) ||
      compareStrings(left.httpMethod, right.httpMethod) ||
      compareStrings(left.url, right.url) ||
      compareStrings(left.urlKind, right.urlKind) ||
      compareStrings(leftEvidence?.path ?? '', rightEvidence?.path ?? '') ||
      (leftEvidence?.startLine ?? 0) - (rightEvidence?.startLine ?? 0) ||
      (leftEvidence?.startCol ?? 0) - (rightEvidence?.startCol ?? 0) ||
      (leftEvidence?.endLine ?? 0) - (rightEvidence?.endLine ?? 0) ||
      (leftEvidence?.endCol ?? 0) - (rightEvidence?.endCol ?? 0)
    )
  })

  const sortedMetrics: Record<string, number> = {}
  for (const key of Object.keys(metrics).sort(compareStrings)) sortedMetrics[key] = metrics[key]
  return {
    factsVersion: FACTS_VERSION,
    workerId: WORKER_ID,
    workerVersion: WORKER_VERSION,
    language: LANGUAGE,
    nodes,
    edges,
    httpCalls,
    diagnostics: sortDiagnostics(diagnostics),
    coverage: { metrics: sortedMetrics },
  }
}

export function extractFacts(rootPath: string): FactsArtifact {
  const rootResolved = path.resolve(rootPath)
  const snapshotRoot = fs.realpathSync(rootResolved)
  if (!fs.statSync(snapshotRoot).isDirectory()) {
    throw new Error('Raiz do snapshot inválida')
  }
  const discoveryDiagnostics: DiagnosticFact[] = []
  const workspaceRoots = discoverWorkspaces(snapshotRoot, discoveryDiagnostics)
  if (workspaceRoots.length === 0) {
    return emptyFacts([
      ...discoveryDiagnostics,
      {
        code: 'TSCONFIG_NOT_FOUND',
        severity: 'warning',
        message: 'tsconfig.json não encontrado no snapshot',
      },
    ])
  }
  const usedModuleKeys = new Set<string>()
  const factsList: FactsArtifact[] = []
  const failedDiagnostics: DiagnosticFact[] = []
  for (const workspaceRoot of workspaceRoots) {
    const loaded = loadWorkspaceConfig(snapshotRoot, workspaceRoot)
    if (!loaded.ok) {
      failedDiagnostics.push(...loaded.diagnostics)
      continue
    }
    factsList.push(extractWorkspaceFacts(snapshotRoot, loaded.config, usedModuleKeys))
  }
  if (factsList.length === 0) {
    return emptyFacts([...discoveryDiagnostics, ...failedDiagnostics])
  }
  if (
    factsList.length === 1 &&
    discoveryDiagnostics.length === 0 &&
    failedDiagnostics.length === 0
  ) {
    return factsList[0]
  }
  return mergeWorkspaceFacts(factsList, [...discoveryDiagnostics, ...failedDiagnostics])
}

function compareHttpCalls(left: HttpCallFact, right: HttpCallFact): number {
  const leftEvidence = left.evidence[0]
  const rightEvidence = right.evidence[0]
  return (
    compareStrings(left.callerKey, right.callerKey) ||
    compareStrings(left.httpMethod, right.httpMethod) ||
    compareStrings(left.url, right.url) ||
    compareStrings(left.urlKind, right.urlKind) ||
    compareStrings(leftEvidence?.path ?? '', rightEvidence?.path ?? '') ||
    (leftEvidence?.startLine ?? 0) - (rightEvidence?.startLine ?? 0) ||
    (leftEvidence?.startCol ?? 0) - (rightEvidence?.startCol ?? 0) ||
    (leftEvidence?.endLine ?? 0) - (rightEvidence?.endLine ?? 0) ||
    (leftEvidence?.endCol ?? 0) - (rightEvidence?.endCol ?? 0)
  )
}

function mergeWorkspaceFacts(
  factsList: FactsArtifact[],
  extraDiagnostics: DiagnosticFact[],
): FactsArtifact {
  const nodeByKey = new Map<string, NodeFact>()
  const edgeByKey = new Map<string, EdgeFact>()
  const httpCalls: HttpCallFact[] = []
  const diagnostics: DiagnosticFact[] = [...extraDiagnostics]
  const metrics: Record<string, number> = {}
  for (const facts of factsList) {
    for (const node of facts.nodes) nodeByKey.set(node.key, node)
    for (const edge of facts.edges) edgeByKey.set(edge.key, edge)
    httpCalls.push(...facts.httpCalls)
    diagnostics.push(...facts.diagnostics)
    for (const [key, value] of Object.entries(facts.coverage.metrics)) {
      metrics[key] = (metrics[key] ?? 0) + value
    }
  }
  const sortedMetrics: Record<string, number> = {}
  for (const key of Object.keys(metrics).sort(compareStrings)) sortedMetrics[key] = metrics[key]
  return {
    factsVersion: FACTS_VERSION,
    workerId: WORKER_ID,
    workerVersion: WORKER_VERSION,
    language: LANGUAGE,
    nodes: [...nodeByKey.values()].sort((left, right) => compareStrings(left.key, right.key)),
    edges: [...edgeByKey.values()].sort((left, right) => compareStrings(left.key, right.key)),
    httpCalls: httpCalls.sort(compareHttpCalls),
    diagnostics: sortDiagnostics(diagnostics),
    coverage: { metrics: sortedMetrics },
  }
}

function extractWorkspaceFacts(
  snapshotRoot: string,
  config: LoadedConfig,
  usedModuleKeys: Set<string>,
): FactsArtifact {
  const diagnostics: DiagnosticFact[] = [...config.diagnostics]
  const module = moduleInfo(snapshotRoot, config, usedModuleKeys)
  const walked = safeWalkSourceFiles(snapshotRoot, config.workspaceRoot, diagnostics)
  const explicitFiles = new Set<string>()
  if (config.files) {
    for (const entry of config.files) {
      const normalized = normalizePattern(entry)
      const targetAbs = path.resolve(config.workspaceRoot, normalized)
      if (!isInsideOrSame(config.workspaceRoot, targetAbs)) {
        diagnostics.push({
          code: 'TSCONFIG_PATH_ESCAPE',
          severity: 'warning',
          message: 'Arquivo do tsconfig fora do workspace do frontend ignorado',
          path: config.configSnapshotRel,
        })
        continue
      }
      const relative = relativePath(config.workspaceRoot, targetAbs)
      if (!existsEntry(targetAbs)) {
        diagnostics.push({
          code: 'FRONTEND_FILE_READ_ERROR',
          severity: 'warning',
          message: 'Arquivo listado no tsconfig não encontrado',
          path: relativePath(snapshotRoot, targetAbs),
        })
        continue
      }
      explicitFiles.add(relative)
    }
  }
  const includePatterns =
    config.include !== undefined ? config.include : config.files !== undefined ? [] : ['**/*']
  const excludePatterns = config.exclude ?? []
  const selected = walked.filter((file) => {
    const matchesFiles = explicitFiles.has(file.workspaceRel)
    const matchesInclude =
      includePatterns.length > 0 &&
      includePatterns.some((pattern) => patternMatches(file.workspaceRel, pattern))
    if (!matchesFiles && !matchesInclude) return false
    return !excludePatterns.some((pattern) => patternMatches(file.workspaceRel, pattern))
  })
  const validFiles = new Map<string, string>()
  for (const file of selected) {
    const read = readTextInside(config.workspaceRoot, file.abs)
    if (!read.ok) {
      const code =
        read.reason === 'too_large'
          ? 'FRONTEND_FILE_TOO_LARGE'
          : read.reason === 'symlink'
            ? 'FRONTEND_FILE_SYMLINK_IGNORED'
            : 'FRONTEND_FILE_READ_ERROR'
      diagnostics.push({
        code,
        severity: 'warning',
        message:
          read.reason === 'too_large'
            ? 'Arquivo frontend acima do limite de leitura'
            : 'Falha ao ler arquivo frontend',
        path: file.snapshotRel,
      })
      continue
    }
    validFiles.set(file.abs, read.text)
  }
  if (validFiles.size === 0) {
    const metrics: Record<string, number> = {
      files_discovered: selected.length,
      files_parsed: 0,
      ui_components: 0,
      functions: 0,
      hooks: 0,
      renders: 0,
      http_calls: 0,
      http_calls_literal: 0,
      http_calls_template: 0,
      http_calls_dynamic: 0,
      routes: 0,
    }
    return factsResult(module.node, [], new Map(), new Map(), [], diagnostics, metrics)
  }
  const rootNames = [...validFiles.keys()].sort(compareStrings)
  const host = makeCompilerHost(config, validFiles)
  const program = ts.createProgram({ rootNames, options: config.options, host })
  const checker = program.getTypeChecker()
  const parsedSources: ParsedSource[] = []
  for (const abs of rootNames) {
    const sf = program.getSourceFile(abs)
    if (!sf) continue
    const workspaceRel = relativePath(config.workspaceRoot, abs)
    const snapshotRel = relativePath(snapshotRoot, abs)
    const syntactic = program.getSyntacticDiagnostics(sf)
    if (syntactic.length > 0) {
      for (const diagnostic of syntactic.slice(0, 20)) {
        const start = diagnostic.start ?? 0
        const position = sf.getLineAndCharacterOfPosition(start)
        diagnostics.push({
          code: 'FRONTEND_PARSE_ERROR',
          severity: 'warning',
          message: 'Erro de sintaxe TypeScript',
          path: snapshotRel,
          startLine: position.line + 1,
          startCol: position.character + 1,
          endLine: position.line + 1,
          endCol: position.character + 1,
        })
      }
      continue
    }
    parsedSources.push({ sf, abs, workspaceRel, snapshotRel })
  }
  const componentKeys = new Set<string>()
  const descriptors: TopLevelDescriptor[] = []
  for (const parsed of parsedSources) {
    descriptors.push(...collectTopLevelDescriptors(parsed, diagnostics, componentKeys))
  }
  const componentByDecl = new Map<ts.Node, string>()
  const ownerByFunctionNode = new Map<ts.Node, string>()
  for (const descriptor of descriptors) {
    ownerByFunctionNode.set(descriptor.functionNode, descriptor.key)
    if (descriptor.nodeKind === 'ui_component') {
      for (const declarationNode of descriptor.declarationNodes) {
        componentByDecl.set(declarationNode, descriptor.key)
      }
    }
  }
  const routesByComponent = new Map<string, Set<string>>()
  for (const parsed of parsedSources) {
    extractRoutes(parsed, checker, componentByDecl, routesByComponent, diagnostics)
  }
  const renderPairs = new Map<string, RenderAccumulator>()
  const httpCalls: HttpCallFact[] = []
  for (const parsed of parsedSources) {
    extractHttpCallsAndRenders(
      parsed,
      checker,
      ownerByFunctionNode,
      componentByDecl,
      componentKeys,
      renderPairs,
      httpCalls,
      diagnostics,
    )
  }
  const componentCount = descriptors.filter((item) => item.nodeKind === 'ui_component').length
  const functionDescriptors = descriptors.filter((item) => item.nodeKind === 'function')
  const hookCount = functionDescriptors.filter((item) => item.functionKind === 'hook').length
  const literalCount = httpCalls.filter((item) => item.urlKind === 'literal').length
  const templateCount = httpCalls.filter((item) => item.urlKind === 'template').length
  const dynamicCount = httpCalls.filter((item) => item.urlKind === 'dynamic').length
  const metrics: Record<string, number> = {
    files_discovered: selected.length,
    files_parsed: parsedSources.length,
    ui_components: componentCount,
    functions: functionDescriptors.length,
    hooks: hookCount,
    renders: renderPairs.size,
    http_calls: httpCalls.length,
    http_calls_literal: literalCount,
    http_calls_template: templateCount,
    http_calls_dynamic: dynamicCount,
    routes: [...routesByComponent.values()].filter((routes) => routes.size > 0).length,
  }
  return factsResult(module.node, descriptors, routesByComponent, renderPairs, httpCalls, diagnostics, metrics)
}
