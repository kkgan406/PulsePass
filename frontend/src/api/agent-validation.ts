import type { AgentAnswer, AgentEvidence, AgentFact } from './agent';

type Check = (value: unknown) => boolean;
const object = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);
const text: Check = (v) => typeof v === 'string' && v.length <= 200000;
const integer: Check = (v) =>
  typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
const positive: Check = (v) => integer(v) && Number(v) > 0;
const finite: Check = (v) =>
  typeof v === 'number' &&
  Number.isFinite(v) &&
  v >= 0 &&
  v <= Number.MAX_SAFE_INTEGER;
const nil: Check = (v) => v === null;
const flag: Check = (v) => typeof v === 'boolean';
const choice =
  (...values: unknown[]): Check =>
  (v) =>
    values.includes(v);
const nullable =
  (check: Check): Check =>
  (v) =>
    v === null || check(v);
const array =
  (check: Check, max: number): Check =>
  (v) =>
    Array.isArray(v) && v.length <= max && v.every(check);
const closed =
  (fields: Record<string, Check>): Check =>
  (v) =>
    object(v) &&
    Object.keys(v).length === Object.keys(fields).length &&
    Object.entries(fields).every(
      ([key, check]) => Object.hasOwn(v, key) && check(v[key]),
    );
export const uuid = (v: unknown): v is string =>
  typeof v === 'string' &&
  /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v);
const eid: Check = (v) => typeof v === 'string' && /^E[0-9a-f]{32}$/.test(v);
const time: Check = (v) =>
  typeof v === 'string' &&
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(v) &&
  Number.isFinite(Date.parse(v)) &&
  new Date(v).toISOString().slice(0, 19) === v.slice(0, 19);
const sameTime = (a: string, b: string) =>
  a.slice(0, 19) === b.slice(0, 19) &&
  (a.slice(19, -1).replace('.', '') || '').padEnd(9, '0') ===
    (b.slice(19, -1).replace('.', '') || '').padEnd(9, '0');
const params: Check = (v) =>
  object(v) &&
  Object.entries(v).every(
    ([key, value]) =>
      ['eventId', 'ticketTypeId'].includes(key) && positive(value),
  );
const sameParams = (a: Record<string, number>, b: Record<string, number>) =>
  Object.keys(a).length === Object.keys(b).length &&
  Object.keys(a).every((key) => a[key] === b[key]);
const health = closed({
  status: choice('UP', 'DOWN', 'UNKNOWN'),
  service: choice('UP', 'DOWN', 'UNKNOWN'),
  database: choice('UP', 'DOWN', 'UNKNOWN'),
  observedAt: time,
});
const poolReasons = [
  'POOL_NOT_SUPPORTED',
  'POOL_NOT_STARTED',
  'POOL_CLOSED',
  'POOL_METRICS_UNAVAILABLE',
];
const pool: Check = (v) => {
  if (
    !object(v) ||
    !closed({
      available: flag,
      observedAt: time,
      active: nullable(integer),
      idle: nullable(integer),
      max: nullable(integer),
      waiting: nullable(integer),
      unavailableReason: nullable(choice(...poolReasons)),
    })(v)
  )
    return false;
  const counts = [v.active, v.idle, v.max, v.waiting];
  return v.available === true
    ? counts.every(integer) && positive(v.max) && v.unavailableReason === null
    : counts.every(nil) && poolReasons.includes(String(v.unavailableReason));
};
const reasonNames = [
  'OUT_OF_STOCK',
  'LIMIT_REACHED',
  'EVENT_NOT_ON_SALE',
  'TICKET_TYPE_NOT_FOUND',
  'IDEMPOTENCY_CONFLICT',
  'INVALID_REQUEST',
  'OTHER',
];
const counters = [
  'requests',
  'newOrders',
  'replays',
  'businessRejections',
  'systemFailures',
  'inProgressResponses',
  'inFlight',
  'latencyCount',
];
const purchase = closed({
  startedAt: time,
  observedAt: time,
  ...Object.fromEntries(counters.map((key) => [key, integer])),
  totalLatencyMillis: finite,
  maxLatencyMillis: finite,
  successRate: nullable((v) => finite(v) && Number(v) <= 1),
  rejectionReasons: (v) =>
    object(v) &&
    Object.entries(v).every(
      ([key, value]) => reasonNames.includes(key) && integer(value),
    ),
});
const metadata = {
  purchase,
  purchaseWindow: choice('SINCE_COLLECTOR_START'),
  latencyUnit: choice('MILLISECONDS'),
  successRateIncludesReplay: choice(true),
  p95Available: choice(false),
};
const metrics = closed(metadata);
const composite = closed({ health, pool, ...metadata });
const stockFields = {
  totalStock: integer,
  availableStock: integer,
  confirmedOrders: integer,
  cancelledOrders: integer,
};
const statistics = closed({
  observedAt: time,
  page: choice(0),
  size: choice(20),
  totalElements: integer,
  totals: closed(stockFields),
  items: array(
    closed({
      eventId: positive,
      ticketTypeId: positive,
      eventStatus: choice('DRAFT', 'PUBLISHED', 'CLOSED'),
      ...stockFields,
    }),
    20,
  ),
});
const tools: Record<string, Check> = {
  get_system_health: health,
  get_database_pool_metrics: pool,
  get_purchase_metrics: metrics,
  get_order_statistics: statistics,
  get_operational_diagnostics: composite,
};
const errors = [
  'TOOL_EXECUTION_FAILED',
  'TOOL_TIMEOUT',
  'OVERALL_TIMEOUT',
  'EXECUTION_BUSY',
  'INTERRUPTED',
  'INVALID_TOOL_RESULT',
];
const evidenceShape = closed({
  executionId: uuid,
  evidenceId: eid,
  callId: (v) => typeof v === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(v),
  tool: choice(...Object.keys(tools)),
  arguments: params,
  status: choice('SUCCESS', 'FAILED'),
  observedAt: nullable(time),
  recordedAt: time,
  data: (v) => v === null || object(v),
  errorCode: nullable(choice(...errors)),
});
const scalar: Check = (v) =>
  v === null ||
  typeof v === 'boolean' ||
  (typeof v === 'string' && v.length <= 500) ||
  finite(v);
const factShape = closed({
  evidenceId: eid,
  field: (v) => typeof v === 'string' && v.length <= 128,
  value: scalar,
  label: (v) => typeof v === 'string' && v.length > 0 && v.length <= 500,
  unit: choice(
    'STATUS',
    'BOOLEAN',
    'CONNECTIONS',
    'COUNT',
    'RATIO_6DP',
    'MILLISECONDS',
  ),
  observedAt: time,
  arguments: params,
  sourceFields: array((v) => typeof v === 'string' && v.length <= 128, 4),
});
function at(data: Record<string, unknown>, field: string): unknown {
  let value: unknown = data;
  for (const key of field.slice(1).split('/')) {
    if (!object(value) || !Object.hasOwn(value, key)) return undefined;
    value = value[key];
  }
  return value;
}
function observation(record: AgentEvidence, field = ''): string | null {
  if (!record.data) return null;
  if (record.tool === 'get_operational_diagnostics') {
    const section = field.startsWith('/health/')
      ? 'health'
      : field.startsWith('/pool/')
        ? 'pool'
        : 'purchase';
    return at(record.data, `/${section}/observedAt`) as string;
  }
  return at(
    record.data,
    record.tool === 'get_purchase_metrics'
      ? '/purchase/observedAt'
      : '/observedAt',
  ) as string;
}
function rounded(numerator: bigint, denominator: bigint): number | null {
  if (!denominator) return null;
  const scaled = numerator * 1000000n,
    q = scaled / denominator,
    r = scaled % denominator;
  return (
    Number(
      q +
        (r * 2n > denominator || (r * 2n === denominator && q % 2n === 1n)
          ? 1n
          : 0n),
    ) / 1000000
  );
}
function decimal(value: number): [bigint, bigint] {
  const [mantissa = '0', exponent = '0'] = String(value)
    .toLowerCase()
    .split('e');
  const digits = mantissa.replace('.', ''),
    power = (mantissa.split('.')[1]?.length ?? 0) - Number(exponent);
  return power >= 0
    ? [BigInt(digits), 10n ** BigInt(power)]
    : [BigInt(digits) * 10n ** BigInt(-power), 1n];
}
function matches(fact: AgentFact, record: AgentEvidence): boolean {
  if (
    record.status !== 'SUCCESS' ||
    !record.data ||
    !sameParams(fact.arguments, record.arguments)
  )
    return false;
  let unit = '',
    sources = [fact.field],
    value: unknown;
  const field = fact.field,
    tool = record.tool;
  const healthPrefix =
    tool === 'get_system_health'
      ? ''
      : tool === 'get_operational_diagnostics'
        ? '/health'
        : null;
  const poolPrefix =
    tool === 'get_database_pool_metrics'
      ? ''
      : tool === 'get_operational_diagnostics'
        ? '/pool'
        : null;
  if (
    healthPrefix !== null &&
    ['status', 'service', 'database'].some(
      (key) => field === `${healthPrefix}/${key}`,
    )
  )
    unit = 'STATUS';
  else if (
    poolPrefix !== null &&
    ['available', 'active', 'idle', 'max', 'waiting'].some(
      (key) => field === `${poolPrefix}/${key}`,
    )
  )
    unit = field.endsWith('/available') ? 'BOOLEAN' : 'CONNECTIONS';
  else if (
    tool === 'get_order_statistics' &&
    [
      '/totalElements',
      ...Object.keys(stockFields).map((key) => `/totals/${key}`),
    ].includes(field)
  )
    unit = 'COUNT';
  else if (
    ['get_purchase_metrics', 'get_operational_diagnostics'].includes(tool)
  ) {
    if (
      counters.some((key) => field === `/purchase/${key}`) ||
      reasonNames.some((key) => field === `/purchase/rejectionReasons/${key}`)
    )
      unit = 'COUNT';
    else if (field === '/purchase/successRate') {
      unit = 'RATIO_6DP';
      sources = [
        '/purchase/newOrders',
        '/purchase/replays',
        '/purchase/businessRejections',
        '/purchase/systemFailures',
      ];
      const counts = sources.map((key) =>
        BigInt(at(record.data!, key) as number),
      );
      value = rounded(
        counts[0]! + counts[1]!,
        counts.reduce((a, b) => a + b, 0n),
      );
    } else if (field === '/purchase/meanLatencyMillis') {
      unit = 'MILLISECONDS';
      sources = ['/purchase/totalLatencyMillis', '/purchase/latencyCount'];
      const [n, d] = decimal(at(record.data, sources[0]!) as number);
      value = rounded(n, d * BigInt(at(record.data, sources[1]!) as number));
    } else if (field === '/purchase/maxLatencyMillis') {
      unit = 'MILLISECONDS';
      if (at(record.data, '/purchase/latencyCount') === 0) {
        sources = [field, '/purchase/latencyCount'];
        value = null;
      }
    }
  }
  if (!unit) return false;
  if (value === undefined) value = at(record.data, field);
  const observed = observation(record, field);
  return (
    value !== undefined &&
    value === fact.value &&
    fact.unit === unit &&
    fact.sourceFields.length === sources.length &&
    sources.every((key, index) => fact.sourceFields[index] === key) &&
    observed !== null &&
    sameTime(fact.observedAt, observed)
  );
}
export function validAnswer(
  value: unknown,
): value is Omit<AgentAnswer, 'requestId'> {
  if (
    !closed({
      executionId: uuid,
      status: choice('COMPLETE', 'INCOMPLETE', 'FAILED'),
      modelMode: choice('MOCK', 'REAL'),
      answerMode: choice('VERIFIED_CLAIMS', 'DETERMINISTIC'),
      answer: (v) => text(v) && String(v).length > 0,
      facts: array(factShape, 260),
      evidence: array(evidenceShape, 10),
      limitations: array((v) => typeof v === 'string' && v.length <= 2000, 30),
    })(value)
  )
    return false;
  const answer = value as Omit<AgentAnswer, 'requestId'>;
  const evidence = new Map<string, AgentEvidence>(),
    calls = new Set<string>();
  for (const record of answer.evidence) {
    if (
      record.executionId !== answer.executionId ||
      evidence.has(record.evidenceId) ||
      calls.has(record.callId) ||
      (record.tool !== 'get_order_statistics' &&
        Object.keys(record.arguments).length !== 0)
    )
      return false;
    evidence.set(record.evidenceId, record);
    calls.add(record.callId);
    if (record.status === 'FAILED') {
      if (
        record.data !== null ||
        record.observedAt !== null ||
        record.errorCode === null
      )
        return false;
      continue;
    }
    if (record.errorCode !== null || !tools[record.tool]!(record.data))
      return false;
    if (record.tool === 'get_operational_diagnostics') {
      if (record.observedAt !== null) return false;
    } else {
      const source = observation(record);
      if (
        record.observedAt === null ||
        source === null ||
        !sameTime(record.observedAt, source)
      )
        return false;
    }
    if (record.tool === 'get_order_statistics') {
      const data = record.data!;
      const items = data.items as Record<string, unknown>[];
      if (
        items.length > Number(data.totalElements) ||
        new Set(items.map((row) => row.ticketTypeId)).size !== items.length ||
        items.some((row) =>
          Object.entries(record.arguments).some(([key, id]) => row[key] !== id),
        )
      )
        return false;
    }
  }
  const unique = new Set<string>();
  for (const fact of answer.facts) {
    const source = evidence.get(fact.evidenceId),
      key = `${fact.evidenceId}:${fact.field}`;
    if (!source || unique.has(key) || !matches(fact, source)) return false;
    unique.add(key);
  }
  const referenced = [...answer.answer.matchAll(/\[([Ee][^\]\r\n]*)\]/g)].map(
    (match) => match[1]!,
  );
  const factIds = new Set(answer.facts.map((fact) => fact.evidenceId));
  if (
    referenced.some((id) => !factIds.has(id)) ||
    [...factIds].some((id) => !referenced.includes(id))
  )
    return false;
  if (answer.status === 'FAILED') return answer.facts.length === 0;
  if (!answer.facts.length) return false;
  return (
    answer.status !== 'COMPLETE' ||
    (answer.answerMode === 'VERIFIED_CLAIMS' &&
      answer.evidence.every((record) => record.status === 'SUCCESS'))
  );
}
