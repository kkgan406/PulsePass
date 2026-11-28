import { expect, it, vi } from 'vitest'
vi.mock('./orders',()=>({cancel:vi.fn()}))
import { cancel } from './orders'
import { cancelAndRefresh, orderStatus } from './order-actions'
it('maps statuses and does not refresh into a fabricated cancellation after failure',async()=>{expect(orderStatus('CONFIRMED')).toBe('已确认');expect(orderStatus('CANCELLED')).toBe('已取消');const refresh=vi.fn();vi.mocked(cancel).mockRejectedValue(new Error('failure'));await expect(cancelAndRefresh(1,2,refresh)).rejects.toThrow();expect(refresh).not.toHaveBeenCalled()})
