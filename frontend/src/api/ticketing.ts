export interface Ticket {
  id: number;
  eventId: number;
  name: string;
  priceCent: number;
  totalStock: number;
  availableStock: number;
  purchasable: boolean;
}
export interface EventView {
  id: number;
  name: string;
  description: string;
  location: string;
  eventStartsAt: string;
  saleStartsAt: string;
  saleEndsAt: string;
  status: 'DRAFT' | 'PUBLISHED' | 'CLOSED';
  salesStatus: string;
  purchasable: boolean;
  observedAt: string;
  ticketTypes: Ticket[];
}
export interface Receipt {
  orderId: string;
  ticketTypeId: number;
  status: 'CONFIRMED';
  amountCent: number;
}
export interface Order {
  orderId: string;
  userId: number;
  ticketTypeId: number;
  amountCent: number;
  status: 'CONFIRMED' | 'CANCELLED';
  createdAt: string;
  cancelledAt: string | null;
}
export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
}
export type EventInput = Pick<
  EventView,
  | 'name'
  | 'description'
  | 'location'
  | 'eventStartsAt'
  | 'saleStartsAt'
  | 'saleEndsAt'
>;
export interface TicketInput {
  name: string;
  priceCent: number;
  totalStock: number;
}
export class TicketError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: string,
    readonly requestId = '',
  ) {
    super(message);
  }
}
const object = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);
const integer = (value: unknown, min = 0): value is number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= min;
const text = (value: unknown): value is string => typeof value === 'string';
const time = (value: unknown): value is string =>
  text(value) &&
  /^\d{4}-\d{2}-\d{2}T.*Z$/.test(value) &&
  Number.isFinite(Date.parse(value));
const bool = (value: unknown): value is boolean => typeof value === 'boolean';
function ticket(value: unknown): value is Ticket {
  return (
    object(value) &&
    integer(value.id, 1) &&
    integer(value.eventId, 1) &&
    text(value.name) &&
    integer(value.priceCent) &&
    integer(value.totalStock, 1) &&
    integer(value.availableStock) &&
    value.availableStock <= value.totalStock &&
    bool(value.purchasable)
  );
}
function eventView(value: unknown): value is EventView {
  return (
    object(value) &&
    integer(value.id, 1) &&
    text(value.name) &&
    text(value.description) &&
    text(value.location) &&
    time(value.eventStartsAt) &&
    time(value.saleStartsAt) &&
    time(value.saleEndsAt) &&
    ['DRAFT', 'PUBLISHED', 'CLOSED'].includes(String(value.status)) &&
    ['DRAFT', 'CLOSED', 'NOT_STARTED', 'ENDED', 'SOLD_OUT', 'ON_SALE'].includes(
      String(value.salesStatus),
    ) &&
    bool(value.purchasable) &&
    time(value.observedAt) &&
    Array.isArray(value.ticketTypes) &&
    value.ticketTypes.every(ticket)
  );
}
function receipt(value: unknown): value is Receipt {
  return (
    object(value) &&
    text(value.orderId) &&
    value.orderId.length > 0 &&
    value.orderId.length <= 40 &&
    integer(value.ticketTypeId, 1) &&
    integer(value.amountCent) &&
    value.status === 'CONFIRMED'
  );
}
function order(value: unknown): value is Order {
  return (
    object(value) &&
    text(value.orderId) &&
    value.orderId.length > 0 &&
    value.orderId.length <= 40 &&
    integer(value.userId, 1) &&
    integer(value.ticketTypeId, 1) &&
    integer(value.amountCent) &&
    time(value.createdAt) &&
    ((value.status === 'CONFIRMED' && value.cancelledAt === null) ||
      (value.status === 'CANCELLED' && time(value.cancelledAt)))
  );
}
function page<T>(guard: (value: unknown) => value is T) {
  return (value: unknown): value is Page<T> =>
    object(value) &&
    integer(value.page) &&
    integer(value.size, 1) &&
    value.size <= 100 &&
    integer(value.totalElements) &&
    Array.isArray(value.items) &&
    value.items.length <= value.size &&
    value.items.every(guard);
}
const messages: Record<string, string> = {
  UNAUTHENTICATED: '会话已失效，请重新登录',
  FORBIDDEN: '当前账号没有操作权限',
  CSRF_INVALID: '安全凭证已失效，请重试',
  OUT_OF_STOCK: '当前票种已售罄',
  LIMIT_REACHED: '你已持有该票种的有效订单',
  EVENT_NOT_ON_SALE: '活动当前不可购票',
  IDEMPOTENCY_CONFLICT: '该购票意图与原票种不一致，请检查订单',
  REQUEST_IN_PROGRESS: '请求处理中，请稍后重试原操作',
  ORDER_NOT_FOUND: '订单不存在或不可访问',
  EVENT_NOT_FOUND: '活动不存在或不可访问',
  CANCELLATION_DEADLINE_PASSED: '活动已开始，无法首次取消订单',
  EVENT_FIELDS_FROZEN: '活动已发布，配置已冻结',
  NO_VALID_TICKET_TYPE: '请先配置至少一个有效票种',
  INVALID_EVENT_SCHEDULE:
    '售票开始必须早于售票结束，售票结束不能晚于活动开始（均为北京时间）',
  INVALID_REQUEST: '请求字段或格式不合法',
};
function invalid(): never {
  throw new TicketError(
    '服务器返回的数据无法确认，请保留原操作重试',
    0,
    'INVALID_RESPONSE',
  );
}
async function request(
  path: string,
  method = 'GET',
  payload?: unknown,
  signal?: AbortSignal,
  key?: string,
): Promise<unknown> {
  const headers: Record<string, string> = {};
  if (method !== 'GET') {
    const csrf = await request('/api/auth/csrf', 'GET', undefined, signal);
    if (
      !object(csrf) ||
      csrf.headerName !== 'X-CSRF-TOKEN' ||
      !text(csrf.token) ||
      !csrf.token ||
      csrf.token.length > 4096
    )
      invalid();
    headers['X-CSRF-TOKEN'] = csrf.token;
    headers['Content-Type'] = 'application/json';
    if (key) headers['Idempotency-Key'] = key;
  }
  let response: Response;
  try {
    const timeout = AbortSignal.timeout(10000);
    response = await fetch(path, {
      method,
      headers,
      body: payload === undefined ? undefined : JSON.stringify(payload),
      credentials: 'same-origin',
      cache: 'no-store',
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    });
  } catch (failure) {
    if (signal?.aborted) throw failure;
    throw new TicketError(
      '网络连接失败，结果尚未确认，请保留原操作重试',
      0,
      'NETWORK_ERROR',
    );
  }
  let data: unknown;
  try {
    data = await response.json();
  } catch {
    return invalid();
  }
  if (!response.ok) {
    const code =
      object(data) &&
      text(data.code) &&
      /^[A-Z][A-Z0-9_]{0,63}$/.test(data.code)
        ? data.code
        : 'HTTP_ERROR';
    const id =
      object(data) &&
      text(data.requestId) &&
      /^[A-Za-z0-9_-]{1,100}$/.test(data.requestId)
        ? data.requestId
        : '';
    throw new TicketError(
      messages[code] ?? '服务暂不可用，请检查输入或稍后重试',
      response.status,
      code,
      id,
    );
  }
  return data;
}
function parse<T>(value: unknown, guard: (value: unknown) => value is T): T {
  if (!guard(value)) invalid();
  return value;
}
export const ticketApi = {
  async adminEvents(index = 0, signal?: AbortSignal): Promise<Page<EventView>> {
    return parse(
      await request(
        `/api/admin/events?page=${index}&size=20`,
        'GET',
        undefined,
        signal,
      ),
      page(eventView),
    );
  },
  async createEvent(
    input: EventInput,
    signal?: AbortSignal,
  ): Promise<EventView> {
    return parse(
      await request('/api/admin/events', 'POST', input, signal),
      eventView,
    );
  },
  async editEvent(
    id: number,
    input: EventInput,
    signal?: AbortSignal,
  ): Promise<EventView> {
    return parse(
      await request(`/api/admin/events/${id}`, 'PATCH', input, signal),
      eventView,
    );
  },
  async addTicket(
    id: number,
    input: TicketInput,
    signal?: AbortSignal,
  ): Promise<Ticket> {
    return parse(
      await request(
        `/api/admin/events/${id}/ticket-types`,
        'POST',
        input,
        signal,
      ),
      ticket,
    );
  },
  async editTicket(
    eventId: number,
    ticketId: number,
    input: TicketInput,
    signal?: AbortSignal,
  ): Promise<Ticket> {
    return parse(
      await request(
        `/api/admin/events/${eventId}/ticket-types/${ticketId}`,
        'PATCH',
        input,
        signal,
      ),
      ticket,
    );
  },
  async publish(id: number, signal?: AbortSignal): Promise<EventView> {
    return parse(
      await request(
        `/api/admin/events/${id}/publish`,
        'POST',
        undefined,
        signal,
      ),
      eventView,
    );
  },
  async close(id: number, signal?: AbortSignal): Promise<EventView> {
    return parse(
      await request(`/api/admin/events/${id}/close`, 'POST', undefined, signal),
      eventView,
    );
  },
  async events(index = 0, signal?: AbortSignal): Promise<Page<EventView>> {
    return parse(
      await request(
        `/api/events?page=${index}&size=20`,
        'GET',
        undefined,
        signal,
      ),
      page(eventView),
    );
  },
  async event(id: number, signal?: AbortSignal): Promise<EventView> {
    return parse(
      await request(`/api/events/${id}`, 'GET', undefined, signal),
      eventView,
    );
  },
  async purchase(
    id: number,
    key: string,
    signal?: AbortSignal,
  ): Promise<Receipt> {
    return parse(
      await request('/api/orders', 'POST', { ticketTypeId: id }, signal, key),
      receipt,
    );
  },
  async orders(index = 0, signal?: AbortSignal): Promise<Page<Order>> {
    return parse(
      await request(
        `/api/orders?page=${index}&size=20`,
        'GET',
        undefined,
        signal,
      ),
      page(order),
    );
  },
  async order(id: string, signal?: AbortSignal): Promise<Order> {
    return parse(
      await request(
        `/api/orders/${encodeURIComponent(id)}`,
        'GET',
        undefined,
        signal,
      ),
      order,
    );
  },
  async cancel(id: string, signal?: AbortSignal): Promise<Order> {
    return parse(
      await request(
        `/api/orders/${encodeURIComponent(id)}/cancel`,
        'POST',
        undefined,
        signal,
      ),
      order,
    );
  },
};
