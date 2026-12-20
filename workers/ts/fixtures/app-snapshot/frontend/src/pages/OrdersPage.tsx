import { Link } from 'react-router-dom'
import { Button } from '@/components/Button'
import { OrderCard } from '@/components/OrderCard'
import { useOrders } from '../hooks/useOrders'

export function OrdersPage() {
  const { create } = useOrders()
  return (
    <main>
      <h1>Pedidos</h1>
      <OrderCard id="1" />
      <Button label="Criar" />
      <button type="button" onClick={() => void create('novo')}>
        Criar
      </button>
      <Link to="/">Início</Link>
    </main>
  )
}
