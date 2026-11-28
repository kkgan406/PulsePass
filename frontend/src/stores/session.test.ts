import { beforeEach, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { ApiError } from '../api/http'
vi.mock('../api/auth',()=>({me:vi.fn(),login:vi.fn(),logout:vi.fn()}))
import * as auth from '../api/auth'
import { useSession } from './session'
beforeEach(()=>{setActivePinia(createPinia());vi.resetAllMocks()})
it('restores identity and treats only 401 as signed out',async()=>{const s=useSession();vi.mocked(auth.me).mockResolvedValueOnce({userId:1,username:'demo',role:'USER'}).mockRejectedValueOnce(new ApiError(403,'Forbidden')).mockRejectedValueOnce(new ApiError(401,''));await s.initialize();expect(s.user?.userId).toBe(1);await expect(s.initialize()).rejects.toMatchObject({status:403});expect(s.user?.userId).toBe(1);await s.initialize();expect(s.user).toBeNull()})
