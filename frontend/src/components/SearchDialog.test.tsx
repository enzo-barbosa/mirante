import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SearchDialog } from './SearchDialog'

describe('SearchDialog', () => {
  afterEach(() => {
    cleanup()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('abre com atalho, prende o foco no diálogo, fecha com Esc e restaura o foco', async () => {
    const onSelect = vi.fn()
    render(<SearchDialog runId="r1" onSelect={onSelect} />)
    const trigger = screen.getByRole('button', { name: /Buscar no modelo/ })
    trigger.focus()

    fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
    const dialog = await screen.findByRole('dialog', { name: 'Busca global no modelo' })
    expect(dialog).toHaveAttribute('aria-modal', 'true')
    expect(dialog).toHaveAccessibleDescription(/Busque nós pelo nome/)
    const input = within(dialog).getByLabelText('Termo de busca')
    const submit = within(dialog).getByRole('button', { name: 'Buscar' })
    const close = within(dialog).getByRole('button', { name: 'Fechar busca' })
    expect(input).toHaveFocus()

    fireEvent.keyDown(input, { key: 'Tab' })
    expect(submit).toHaveFocus()
    fireEvent.keyDown(submit, { key: 'Tab' })
    expect(close).toHaveFocus()
    fireEvent.keyDown(close, { key: 'Tab' })
    expect(input).toHaveFocus()
    fireEvent.keyDown(input, { key: 'Tab', shiftKey: true })
    expect(close).toHaveFocus()

    fireEvent.keyDown(window, { key: 'Escape' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(trigger).toHaveFocus()
  })
})
