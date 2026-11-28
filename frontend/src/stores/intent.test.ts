import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { ApiError } from '../api/http'
vi.mock('../api/orders',()=>({purchase:vi.fn()}))
import { purchase } from '../api/orders'
import { useIntent } from './intent'
describe('purchase intents',()=>{
 beforeEach(()=>{setActivePinia(createPinia());vi.resetAllMocks()})
 it('reuses an unknown request and creates a new key after success',async()=>{const api=vi.mocked(purchase);api.mockRejectedValueOnce(new ApiError(null,'NETWORK_ERROR',true)).mockResolvedValue({orderId:1,userId:7,activityId:1,ticketTypeId:2,status:'CONFIRMED',priceSnapshot:1,createdAt:''});const s=useIntent();await expect(s.submit(7,2)).rejects.toBeInstanceOf(ApiError);const key=s.pending!.key;await expect(s.submit(7,3)).rejects.toThrow('PENDING_INTENT');expect(await s.submit(7,2)).toMatchObject({orderId:1});expect(api.mock.calls[1][2]).toBe(key);expect(s.pending).toBeNull();await s.submit(7,2);expect(api.mock.calls[2][2]).not.toBe(key)})
 it('does not report success on a final error',async()=>{vi.mocked(purchase).mockRejectedValue(new ApiError(409,'Sold out'));const s=useIntent();await expect(s.submit(2,4)).rejects.toMatchObject({status:409});expect(s.pending).toBeNull()})
})
