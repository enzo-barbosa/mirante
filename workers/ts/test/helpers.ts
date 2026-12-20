import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'

export function createSnapshot(files: Record<string, string | Buffer>): string {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'mirante-ts-worker-test-'))
  for (const [relative, content] of Object.entries(files)) {
    const target = path.join(directory, relative)
    fs.mkdirSync(path.dirname(target), { recursive: true })
    fs.writeFileSync(target, content)
  }
  return directory
}

export function withSnapshot<T>(
  files: Record<string, string | Buffer>,
  action: (root: string) => T,
): T {
  const root = createSnapshot(files)
  try {
    return action(root)
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
}

export function defaultTsconfig(): Record<string, unknown> {
  return {
    compilerOptions: {
      target: 'ES2022',
      module: 'ESNext',
      moduleResolution: 'Bundler',
      jsx: 'react-jsx',
      strict: true,
    },
    include: ['src'],
  }
}

export function frontendFiles(
  files: Record<string, string | Buffer>,
  options: { packageJson?: string | null; tsconfig?: Record<string, unknown> } = {},
): Record<string, string | Buffer> {
  const result: Record<string, string | Buffer> = {
    'frontend/tsconfig.json': JSON.stringify(options.tsconfig ?? defaultTsconfig(), null, 2),
  }
  if (options.packageJson !== null) {
    result['frontend/package.json'] = options.packageJson ?? '{"name":"demo-web"}\n'
  }
  for (const [relative, content] of Object.entries(files)) {
    result[`frontend/${relative}`] = content
  }
  return result
}
