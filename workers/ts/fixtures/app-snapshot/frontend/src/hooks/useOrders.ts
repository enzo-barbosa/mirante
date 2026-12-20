import { api } from '../lib/api'

export function useOrders() {
  const create = async (name: string) => api.post('/api/orders', { name })
  return { create }
}
