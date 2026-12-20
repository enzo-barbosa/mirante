import { describe, expect, it } from 'vitest'
import { formatBytes, formatDateTime, STATUS_LABELS } from './format'

describe('format', () => {
  it('formata bytes e datas com fallbacks', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(-1)).toBe('0 B')
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(1536)).toBe('1.5 KiB')
    expect(formatBytes(250 * 1024 * 1024)).toBe('250 MiB')
    expect(formatDateTime(null)).toBe('—')
    expect(formatDateTime('inválida')).toBe('inválida')
    expect(formatDateTime('2026-12-20T12:00:00Z')).not.toBe('—')
    expect(STATUS_LABELS.cancelled).toBe('Cancelada')
  })
})
