import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { monitoringApi } from './monitoring';
import { diagnostics, statistics } from '../test/monitoring-fixtures';

const fetcher = vi.fn<typeof fetch>();
const reply = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), { status });
beforeEach(() => {
  fetcher.mockReset();
  vi.stubGlobal('fetch', fetcher);
});
afterEach(() => vi.unstubAllGlobals());
it('reads real diagnostics through fixed same-origin uncached GET with cancellation', async () => {
  fetcher.mockResolvedValue(reply(diagnostics));
  const controller = new AbortController();
  expect(await monitoringApi.diagnostics(controller.signal)).toEqual(
    diagnostics,
  );
  expect(fetcher).toHaveBeenCalledWith(
    '/api/admin/diagnostics',
    expect.objectContaining({
      method: 'GET',
      credentials: 'same-origin',
      cache: 'no-store',
      signal: expect.any(AbortSignal),
    }),
  );
  const signal = fetcher.mock.calls[0]![1]!.signal!;
  controller.abort();
  expect(signal.aborted).toBe(true);
});
it('sends only declared statistics filters with default page and size', async () => {
  fetcher.mockResolvedValue(reply(statistics));
  expect(
    await monitoringApi.statistics({ eventId: 1, ticketTypeId: 2 }),
  ).toEqual(statistics);
  const url = new URL(String(fetcher.mock.calls[0]![0]), 'http://localhost');
  expect(url.pathname).toBe('/api/admin/order-statistics');
  expect(Object.fromEntries(url.searchParams)).toEqual({
    eventId: '1',
    ticketTypeId: '2',
    page: '0',
    size: '20',
  });
});
it('keeps unavailable pool null values rather than inventing zeros', async () => {
  const data = structuredClone(diagnostics);
  data.pool = {
    available: false,
    observedAt: data.pool.observedAt,
    active: null,
    idle: null,
    max: null,
    waiting: null,
    unavailableReason: 'POOL_CLOSED',
  };
  fetcher.mockResolvedValue(reply(data));
  expect((await monitoringApi.diagnostics()).pool.active).toBeNull();
});
it.each(['missing', 'negative', 'rate', 'time', 'fake-pool', 'unknown-reason'])(
  'rejects invalid diagnostics: %s',
  async (kind) => {
    const data = structuredClone(diagnostics);
    if (kind === 'missing') Object.assign(data, { purchase: { requests: 0 } });
    if (kind === 'negative') data.purchase.requests = -1;
    if (kind === 'rate') data.purchase.successRate = 1;
    if (kind === 'time') data.health.observedAt = 'not-a-time';
    if (kind === 'fake-pool') {
      data.pool.available = false;
      data.pool.unavailableReason = 'POOL_CLOSED';
    }
    if (kind === 'unknown-reason')
      data.purchase.rejectionReasons = { PRIVATE_USER_123: 2 };
    fetcher.mockResolvedValue(reply(data));
    await expect(monitoringApi.diagnostics()).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    });
  },
);
it('accepts genuine empty statistics and reports inconsistent inventory without hiding it', async () => {
  fetcher.mockResolvedValueOnce(
    reply({
      ...statistics,
      totalElements: 0,
      items: [],
      totals: {
        totalStock: 0,
        availableStock: 0,
        confirmedOrders: 0,
        cancelledOrders: 0,
      },
    }),
  );
  expect((await monitoringApi.statistics()).items).toEqual([]);
  const inconsistent = structuredClone(statistics);
  inconsistent.items[0]!.availableStock = 6;
  fetcher.mockResolvedValueOnce(reply(inconsistent));
  expect((await monitoringApi.statistics()).items[0]!.availableStock).toBe(6);
});
it.each(['unsafe', 'page', 'missing'])(
  'rejects invalid statistics: %s',
  async (kind) => {
    const data = structuredClone(statistics);
    if (kind === 'unsafe') data.totals.totalStock = Number.MAX_SAFE_INTEGER + 1;
    if (kind === 'page') data.page = 1;
    if (kind === 'missing') Object.assign(data, { items: [{}] });
    fetcher.mockResolvedValue(reply(data));
    await expect(monitoringApi.statistics()).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    });
  },
);
it.each([
  { eventId: 0 },
  { ticketTypeId: 1.5 },
  { size: 101 },
  { page: 2147483648 },
  { page: 0, url: 'http://example.invalid' },
])('rejects invalid query before fetch: %j', async (query) => {
  await expect(monitoringApi.statistics(query)).rejects.toMatchObject({
    code: 'INVALID_STATISTICS_QUERY',
  });
  expect(fetcher).not.toHaveBeenCalled();
});
it.each([401, 403, 503])(
  'handles HTTP %s without reflecting raw secret messages',
  async (status) => {
    fetcher.mockResolvedValue(
      reply(
        {
          code:
            status === 401
              ? 'UNAUTHENTICATED'
              : status === 403
                ? 'FORBIDDEN'
                : 'DIAGNOSTICS_UNAVAILABLE',
          message: 'private-password',
          requestId: 'req-test-1',
        },
        status,
      ),
    );
    try {
      await monitoringApi.diagnostics();
      throw new Error('Expected rejection');
    } catch (error) {
      expect(error).toMatchObject({ status, requestId: 'req-test-1' });
      expect(String(error)).not.toContain('private-password');
    }
  },
);
it('distinguishes malformed JSON and network failure from zero metrics', async () => {
  fetcher.mockResolvedValueOnce(new Response('not-json'));
  await expect(monitoringApi.diagnostics()).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  });
  fetcher.mockRejectedValueOnce(new TypeError('private-network-detail'));
  await expect(monitoringApi.diagnostics()).rejects.toMatchObject({
    code: 'NETWORK_ERROR',
  });
});
