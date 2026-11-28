import { jsonBody, request } from './http'
import type { Order } from './types'
export const orders = (page = 0) => request<Order[]>(`/api/v1/orders?page=${page}`)
export const purchase = (userId: number, ticketTypeId: number, key: string) => request<Order>('/api/v1/purchases', { ...jsonBody({ userId, ticketTypeId }), headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key } })
export const cancel = (orderId: number, userId: number) => request<Order>(`/api/v1/orders/${orderId}/cancel`, jsonBody({ userId }))
