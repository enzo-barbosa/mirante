import assert from 'node:assert/strict'
import * as fs from 'node:fs'

type JsonSchema = {
  $ref?: string
  type?: string | string[]
  const?: unknown
  enum?: unknown[]
  pattern?: string
  minLength?: number
  maxLength?: number
  minimum?: number
  minItems?: number
  required?: string[]
  properties?: Record<string, JsonSchema>
  additionalProperties?: boolean | JsonSchema
  items?: JsonSchema
}

type SchemaRoot = JsonSchema & { $defs?: Record<string, JsonSchema> }

function typeMatches(expected: string, value: unknown): boolean {
  switch (expected) {
    case 'object':
      return typeof value === 'object' && value !== null && !Array.isArray(value)
    case 'array':
      return Array.isArray(value)
    case 'string':
      return typeof value === 'string'
    case 'integer':
      return typeof value === 'number' && Number.isInteger(value)
    case 'number':
      return typeof value === 'number'
    case 'boolean':
      return typeof value === 'boolean'
    case 'null':
      return value === null
    default:
      return false
  }
}

function validate(
  schema: JsonSchema,
  value: unknown,
  root: SchemaRoot,
  location: string,
  errors: string[],
): void {
  if (schema.$ref) {
    const match = /^#\/\$defs\/(.+)$/.exec(schema.$ref)
    const target = match ? root.$defs?.[match[1]] : undefined
    if (!target) {
      errors.push(`${location}: referência desconhecida ${schema.$ref}`)
      return
    }
    validate(target, value, root, location, errors)
    return
  }
  if (schema.type !== undefined) {
    const expected = Array.isArray(schema.type) ? schema.type : [schema.type]
    if (!expected.some((type) => typeMatches(type, value))) {
      errors.push(`${location}: tipo esperado ${expected.join('|')}`)
      return
    }
  }
  if (schema.const !== undefined && value !== schema.const) {
    errors.push(`${location}: esperado valor constante ${String(schema.const)}`)
  }
  if (schema.enum && !schema.enum.includes(value)) {
    errors.push(`${location}: valor fora do enum`)
  }
  if (typeof value === 'string') {
    if (schema.pattern && !new RegExp(schema.pattern).test(value)) {
      errors.push(`${location}: string fora do padrão`)
    }
    if (schema.minLength !== undefined && value.length < schema.minLength) {
      errors.push(`${location}: string curta demais`)
    }
    if (schema.maxLength !== undefined && value.length > schema.maxLength) {
      errors.push(`${location}: string longa demais`)
    }
  }
  if (typeof value === 'number' && schema.minimum !== undefined && value < schema.minimum) {
    errors.push(`${location}: número abaixo do mínimo`)
  }
  if (Array.isArray(value)) {
    if (schema.minItems !== undefined && value.length < schema.minItems) {
      errors.push(`${location}: lista curta demais`)
    }
    if (schema.items) {
      value.forEach((item, index) => {
        validate(schema.items as JsonSchema, item, root, `${location}[${index}]`, errors)
      })
    }
  }
  if (typeof value === 'object' && value !== null && !Array.isArray(value)) {
    const record = value as Record<string, unknown>
    for (const required of schema.required ?? []) {
      if (!(required in record)) errors.push(`${location}: campo obrigatório ausente ${required}`)
    }
    const properties = schema.properties ?? {}
    for (const [key, propertyValue] of Object.entries(record)) {
      const propertySchema = properties[key]
      if (propertySchema) {
        validate(propertySchema, propertyValue, root, `${location}.${key}`, errors)
      } else if (schema.additionalProperties === false) {
        errors.push(`${location}: campo adicional não permitido ${key}`)
      } else if (typeof schema.additionalProperties === 'object') {
        validate(schema.additionalProperties, propertyValue, root, `${location}.${key}`, errors)
      }
    }
  }
}

export function assertMatchesFactsSchema(facts: unknown): void {
  const schemaPath = 'contracts/schemas/facts/v0/facts.schema.json'
  const candidates = [
    schemaPath,
    `../../${schemaPath}`,
    `../../../${schemaPath}`,
    `../../../../${schemaPath}`,
  ]
  const resolved = candidates.find((candidate) => fs.existsSync(candidate))
  assert.ok(resolved, `schema não encontrado a partir de ${process.cwd()}`)
  const schema = JSON.parse(fs.readFileSync(resolved, 'utf8')) as SchemaRoot
  const errors: string[] = []
  validate(schema, facts, schema, '$', errors)
  assert.deepEqual(errors, [])
}
