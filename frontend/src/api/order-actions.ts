import { cancel } from './orders'
export function orderStatus(status: string) { return ({CONFIRMED:'已确认',CANCELLED:'已取消'} as Record<string,string>)[status] ?? status }
export async function cancelAndRefresh(orderId: number, userId: number, refresh: () => Promise<void>) {
  await cancel(orderId, userId)
  await refresh()
}
