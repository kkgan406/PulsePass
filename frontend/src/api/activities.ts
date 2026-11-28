import { request } from './http'
import type { Activity, Ticket } from './types'
export const activities = (page = 0) => request<Activity[]>(`/api/v1/activities?page=${page}&pageSize=20`)
export const activity = (id: string) => request<Activity>(`/api/v1/activities/${encodeURIComponent(id)}`)
export const tickets = (id: string) => request<Ticket[]>(`/api/v1/activities/${encodeURIComponent(id)}/ticket-types`)
