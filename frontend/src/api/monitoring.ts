export interface PurchaseMetrics {
  startedAt: string;
  observedAt: string;
  requests: number;
  newOrders: number;
  replays: number;
  businessRejections: number;
  inProgressResponses: number;
  systemFailures: number;
  inFlight: number;
  latencyCount: number;
  totalLatencyMillis: number;
  maxLatencyMillis: number;
  successRate: number | null;
  rejectionReasons: Record<string, number>;
}
export interface Diagnostics {
  health: {
    status: 'UP' | 'DOWN' | 'UNKNOWN';
    service: 'UP' | 'DOWN' | 'UNKNOWN';
    database: 'UP' | 'DOWN';
    observedAt: string;
  };
  pool: {
    available: boolean;
    observedAt: string;
    active: number | null;
    idle: number | null;
    max: number | null;
    waiting: number | null;
    unavailableReason: string | null;
  };
  purchase: PurchaseMetrics;
  purchaseWindow: 'SINCE_COLLECTOR_START';
  latencyUnit: 'MILLISECONDS';
  successRateIncludesReplay: true;
  p95Available: false;
}
export interface Totals {
  totalStock: number;
  availableStock: number;
  confirmedOrders: number;
  cancelledOrders: number;
}
export interface TicketStatistics extends Totals {
  eventId: number;
  eventName: string;
  eventStatus: 'DRAFT' | 'PUBLISHED' | 'CLOSED';
  ticketTypeId: number;
  ticketName: string;
}
export interface Statistics {
  observedAt: string;
  page: number;
  size: number;
  totalElements: number;
  totals: Totals;
  items: TicketStatistics[];
}
export interface StatisticsFilter {
  eventId?: number;
  ticketTypeId?: number;
  page?: number;
  size?: number;
}
export class MonitoringError extends Error {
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
const finite = (value: unknown): value is number =>
  typeof value === 'number' && Number.isFinite(value) && value >= 0;
const time = (value: unknown): value is string =>
  typeof value === 'string' &&
  /^\d{4}-\d{2}-\d{2}T.*Z$/.test(value) &&
  Number.isFinite(Date.parse(value));
const text = (value: unknown): value is string => typeof value === 'string';
const reasons = new Set([
  'OUT_OF_STOCK',
  'LIMIT_REACHED',
  'EVENT_NOT_ON_SALE',
  'TICKET_TYPE_NOT_FOUND',
  'IDEMPOTENCY_CONFLICT',
  'INVALID_REQUEST',
  'OTHER',
]);
const poolReasons = new Set([
  'POOL_NOT_SUPPORTED',
  'POOL_CLOSED',
  'POOL_NOT_STARTED',
  'POOL_METRICS_UNAVAILABLE',
]);
function invalid(status = 0): never {
  throw new MonitoringError(
    '返回的数据无法确认，请重新读取',
    status,
    'INVALID_RESPONSE',
  );
}
function purchase(value: unknown): value is PurchaseMetrics {
  if (
    !object(value) ||
    !time(value.startedAt) ||
    !time(value.observedAt) ||
    !integer(value.requests) ||
    !integer(value.newOrders) ||
    !integer(value.replays) ||
    !integer(value.businessRejections) ||
    !integer(value.inProgressResponses) ||
    !integer(value.systemFailures) ||
    !integer(value.inFlight) ||
    !integer(value.latencyCount) ||
    !finite(value.totalLatencyMillis) ||
    !finite(value.maxLatencyMillis) ||
    value.maxLatencyMillis > value.totalLatencyMillis ||
    !object(value.rejectionReasons)
  )
    return false;
  if (
    Object.entries(value.rejectionReasons).some(
      ([key, count]) => !reasons.has(key) || !integer(count),
    )
  )
    return false;
  if (
    Object.values(value.rejectionReasons).reduce<number>(
      (sum, count) => sum + Number(count),
      0,
    ) !== value.businessRejections
  )
    return false;
  const denominator =
    value.newOrders +
    value.replays +
    value.businessRejections +
    value.systemFailures;
  if (
    value.latencyCount !== denominator + value.inProgressResponses ||
    value.requests !== value.latencyCount + value.inFlight
  )
    return false;
  if (!denominator) return value.successRate === null;
  return (
    finite(value.successRate) &&
    value.successRate <= 1 &&
    Math.abs(
      value.successRate - (value.newOrders + value.replays) / denominator,
    ) < 1e-12
  );
}
function diagnostic(value: unknown): value is Diagnostics {
  if (!object(value) || !object(value.health) || !object(value.pool))
    return false;
  const health = value.health,
    pool = value.pool;
  if (
    !['UP', 'DOWN', 'UNKNOWN'].includes(String(health.status)) ||
    !['UP', 'DOWN', 'UNKNOWN'].includes(String(health.service)) ||
    !['UP', 'DOWN'].includes(String(health.database)) ||
    !time(health.observedAt) ||
    !time(pool.observedAt)
  )
    return false;
  const counts = [pool.active, pool.idle, pool.max, pool.waiting];
  const validPool =
    pool.available === true
      ? counts.every((n) => integer(n)) &&
        integer(pool.max, 1) &&
        pool.unavailableReason === null
      : pool.available === false &&
        counts.every((n) => n === null) &&
        text(pool.unavailableReason) &&
        poolReasons.has(pool.unavailableReason);
  return (
    validPool &&
    purchase(value.purchase) &&
    value.purchaseWindow === 'SINCE_COLLECTOR_START' &&
    value.latencyUnit === 'MILLISECONDS' &&
    value.successRateIncludesReplay === true &&
    value.p95Available === false
  );
}
function totals(value: unknown): value is Totals {
  return (
    object(value) &&
    integer(value.totalStock) &&
    integer(value.availableStock) &&
    integer(value.confirmedOrders) &&
    integer(value.cancelledOrders)
  );
}
function ticket(value: unknown): value is TicketStatistics {
  return (
    totals(value) &&
    object(value) &&
    integer(value.eventId, 1) &&
    text(value.eventName) &&
    text(value.ticketName) &&
    integer(value.ticketTypeId, 1) &&
    ['DRAFT', 'PUBLISHED', 'CLOSED'].includes(String(value.eventStatus))
  );
}
function stats(value: unknown, filter: StatisticsFilter): value is Statistics {
  return (
    object(value) &&
    time(value.observedAt) &&
    value.page === filter.page &&
    value.size === filter.size &&
    integer(value.totalElements) &&
    totals(value.totals) &&
    Array.isArray(value.items) &&
    value.items.length <= filter.size! &&
    value.items.length <= value.totalElements &&
    value.items.every(ticket) &&
    value.items.every(
      (row) =>
        (filter.eventId === undefined || row.eventId === filter.eventId) &&
        (filter.ticketTypeId === undefined ||
          row.ticketTypeId === filter.ticketTypeId),
    ) &&
    new Set(value.items.map((row) => row.ticketTypeId)).size ===
      value.items.length
  );
}
const messages: Record<string, string> = {
  UNAUTHENTICATED: '会话已失效，请重新登录',
  FORBIDDEN: '当前账号没有监控权限',
  INVALID_STATISTICS_QUERY: '统计筛选参数不合法',
  DIAGNOSTICS_UNAVAILABLE: '诊断或统计服务暂不可用',
  AUTH_UNAVAILABLE: '认证服务暂不可用',
  INTERNAL_ERROR: '监控读取未能完成',
};
async function request(path: string, signal?: AbortSignal): Promise<unknown> {
  let response: Response;
  try {
    const timeout = AbortSignal.timeout(10000);
    response = await fetch(path, {
      method: 'GET',
      credentials: 'same-origin',
      cache: 'no-store',
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    });
  } catch (error) {
    if (signal?.aborted) throw error;
    throw new MonitoringError(
      '网络连接失败，无法读取监控数据',
      0,
      'NETWORK_ERROR',
    );
  }
  let data: unknown;
  try {
    data = await response.json();
  } catch {
    invalid(response.status);
  }
  if (!response.ok) {
    const code =
      object(data) && text(data.code) && Object.hasOwn(messages, data.code)
        ? data.code
        : 'HTTP_ERROR';
    const id =
      object(data) &&
      text(data.requestId) &&
      /^[A-Za-z0-9_-]{1,100}$/.test(data.requestId)
        ? data.requestId
        : '';
    throw new MonitoringError(
      messages[code] ?? '监控服务暂不可用，请稍后重试',
      response.status,
      code,
      id,
    );
  }
  return data;
}
export const monitoringApi = {
  async diagnostics(signal?: AbortSignal): Promise<Diagnostics> {
    const data = await request('/api/admin/diagnostics', signal);
    if (!diagnostic(data)) invalid();
    return data;
  },
  async statistics(
    filter: StatisticsFilter = {},
    signal?: AbortSignal,
  ): Promise<Statistics> {
    const query = {
      ...filter,
      page: filter.page ?? 0,
      size: filter.size ?? 20,
    };
    if (
      Object.keys(query).some(
        (key) => !['eventId', 'ticketTypeId', 'page', 'size'].includes(key),
      ) ||
      !integer(query.page) ||
      query.page > 2147483647 ||
      !integer(query.size, 1) ||
      query.size > 100 ||
      (query.eventId !== undefined && !integer(query.eventId, 1)) ||
      (query.ticketTypeId !== undefined && !integer(query.ticketTypeId, 1))
    ) {
      throw new MonitoringError(
        '统计筛选参数不合法',
        400,
        'INVALID_STATISTICS_QUERY',
      );
    }
    const parameters = new URLSearchParams();
    for (const [key, value] of Object.entries(query))
      if (value !== undefined) parameters.set(key, String(value));
    const data = await request(
      `/api/admin/order-statistics?${parameters}`,
      signal,
    );
    if (!stats(data, query)) invalid();
    return data;
  },
};
