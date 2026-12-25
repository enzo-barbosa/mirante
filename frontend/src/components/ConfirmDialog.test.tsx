import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { useState } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ConfirmDialog } from './ConfirmDialog'

function Host({ busy = false, onConfirm = vi.fn() }: { busy?: boolean; onConfirm?: () => void }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        Excluir item
      </button>
      <ConfirmDialog
        open={open}
        title="Excluir item"
        description="Esta ação não pode ser desfeita."
        confirmLabel="Confirmar exclusão"
        busy={busy}
        onConfirm={onConfirm}
        onCancel={() => setOpen(false)}
      />
    </>
  )
}

describe('ConfirmDialog', () => {
  afterEach(() => {
    cleanup()
    vi.restoreAllMocks()
  })

  it('abre com foco seguro, prende Tab, fecha com Esc e restaura o foco', () => {
    render(<Host />)
    const trigger = screen.getByRole('button', { name: 'Excluir item' })
    trigger.focus()
    fireEvent.click(trigger)

    const dialog = screen.getByRole('dialog', { name: 'Excluir item' })
    expect(dialog).toHaveAttribute('aria-modal', 'true')
    expect(dialog).toHaveAccessibleDescription('Esta ação não pode ser desfeita.')
    const cancel = screen.getByRole('button', { name: 'Cancelar' })
    const confirm = screen.getByRole('button', { name: 'Confirmar exclusão' })
    expect(cancel).toHaveFocus()

    fireEvent.keyDown(cancel, { key: 'Tab' })
    expect(confirm).toHaveFocus()
    fireEvent.keyDown(confirm, { key: 'Tab' })
    expect(cancel).toHaveFocus()
    fireEvent.keyDown(cancel, { key: 'Tab', shiftKey: true })
    expect(confirm).toHaveFocus()

    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(trigger).toHaveFocus()
  })

  it('confirma a ação pelo botão', () => {
    const onConfirm = vi.fn()
    render(<Host onConfirm={onConfirm} />)
    fireEvent.click(screen.getByRole('button', { name: 'Excluir item' }))
    fireEvent.click(screen.getByRole('button', { name: 'Confirmar exclusão' }))
    expect(onConfirm).toHaveBeenCalledTimes(1)
  })

  it('mantém o diálogo aberto e desabilita botões quando busy', () => {
    render(<Host busy />)
    fireEvent.click(screen.getByRole('button', { name: 'Excluir item' }))
    expect(screen.getByRole('button', { name: 'Cancelar' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Confirmando…' })).toBeDisabled()
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.getByRole('dialog', { name: 'Excluir item' })).toBeInTheDocument()
  })
})
