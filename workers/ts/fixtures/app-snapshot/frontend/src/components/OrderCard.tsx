import { api } from '../lib/api'
import { Button } from './Button'

export const OrderCard = ({ id }: { id: string }) => {
  const reload = async () => {
    await api.get(`/api/orders/${id}`)
  }

  return (
    <article>
      <Button label="Recarregar" />
      <button type="button" onClick={() => void reload()}>
        Atualizar
      </button>
    </article>
  )
}
