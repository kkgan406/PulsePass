import { request } from './http'
import type { User } from './types'
export const me = () => request<User>('/api/v1/auth/me')
export const login = (username: string, password: string) => request<void>('/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ username, password }) })
export const logout = () => request<void>('/api/v1/auth/logout', { method: 'POST' })
