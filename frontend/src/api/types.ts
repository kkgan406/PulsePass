export interface User { userId: number; username: string; role: string }
export interface Activity { id: number; name: string; startsAt: string; saleStartsAt: string; saleEndsAt: string; status: string }
export interface Ticket { id: number; activityId: number; name: string; price: number; status: string; total: number; available: number }
export interface Order { orderId: number; activityId: number; ticketTypeId: number; userId: number; status: string; priceSnapshot: number; createdAt: string }
