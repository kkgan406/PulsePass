import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, message, request } from './http'
afterEach(()=>vi.unstubAllGlobals())
describe('HTTP boundary',()=>{
 it('distinguishes authentication, permission and conflicts',()=>{expect(message(new ApiError(401,''))).toContain('登录');expect(message(new ApiError(403,''))).toContain('权限');expect(message(new ApiError(409,'Sold out'))).toContain('售罄')})
 it('obtains the advertised CSRF header before a mutation',async()=>{vi.stubGlobal('window',globalThis);const fetch=vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({token:'token',headerName:'X-CSRF-TOKEN'}),{status:200})).mockResolvedValueOnce(new Response(null,{status:204}));vi.stubGlobal('fetch',fetch);await request('/api/v1/auth/logout',{method:'POST'});expect(fetch).toHaveBeenCalledTimes(2);expect((fetch.mock.calls[1][1].headers as Headers).get('X-CSRF-TOKEN')).toBe('token')})
 it('preserves 403 without converting it to 401',async()=>{vi.stubGlobal('window',globalThis);vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response('{"error":"Forbidden"}',{status:403})));await expect(request('/api/v1/orders')).rejects.toMatchObject({status:403})})
})
