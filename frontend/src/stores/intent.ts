import { defineStore } from 'pinia'
import { ref } from 'vue'
import { ApiError } from '../api/http'
import { purchase } from '../api/orders'
export interface Intent { userId: number; ticketTypeId: number; key: string }
export function makeIntent(userId: number, ticketTypeId: number): Intent { return { userId, ticketTypeId, key: crypto.randomUUID() } }
export const useIntent = defineStore('purchase-intent', () => {
  const pending = ref<Intent | null>(null); const busy = ref(false)
  async function submit(userId: number, ticketTypeId: number) {
    if (busy.value) throw new Error('BUSY')
    if (pending.value && (pending.value.userId !== userId || pending.value.ticketTypeId !== ticketTypeId)) throw new Error('PENDING_INTENT')
    if (!pending.value) pending.value = makeIntent(userId, ticketTypeId)
    const current = pending.value; busy.value = true
    try { const result = await purchase(current.userId, current.ticketTypeId, current.key); pending.value = null; return result }
    catch (e) { if (e instanceof ApiError && !e.uncertain) pending.value = null; throw e }
    finally { busy.value = false }
  }
  return { pending, busy, submit }
})
