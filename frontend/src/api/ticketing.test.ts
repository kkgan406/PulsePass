import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ticketApi } from './ticketing';

export const event = {
  id: 1,
  name: '周末音乐会',
  description: '现场演出',
  location: '城市剧场',
  eventStartsAt: '2027-01-03T12:00:00Z',
  saleStartsAt: '2026-12-01T12:00:00Z',
  saleEndsAt: '2027-01-02T12:00:00Z',
  status: 'PUBLISHED',
  salesStatus: 'ON_SALE',
  purchasable: true,
  observedAt: '2026-12-11T12:00:00Z',
  ticketTypes: [
    {
      id: 2,
      eventId: 1,
      name: '普通票',
      priceCent: 19900,
      totalStock: 3,
      availableStock: 3,
      purchasable: true,
    },
  ],
};
export const order = {
  orderId: 'ORD-demo',
  userId: 7,
  ticketTypeId: 2,
  amountCent: 19900,
  status: 'CONFIRMED',
  createdAt: '2026-12-11T12:00:00Z',
  cancelledAt: null,
};
const receipt = {
  orderId: 'ORD-demo',
  ticketTypeId: 2,
  amountCent: 19900,
  status: 'CONFIRMED',
};
const mock = vi.fn<typeof fetch>();
const reply = (value: unknown, status = 200) =>
  new Response(JSON.stringify(value), { status });
const csrf = () =>
  reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic-token' });
beforeEach(() => {
  mock.mockReset();
  vi.stubGlobal('fetch', mock);
});
afterEach(() => vi.unstubAllGlobals());

it('reads public activity pages without caching and validates details', async () => {
  mock
    .mockResolvedValueOnce(
      reply({ items: [event], page: 1, size: 20, totalElements: 21 }),
    )
    .mockResolvedValueOnce(reply(event));
  expect((await ticketApi.events(1)).items).toEqual([event]);
  expect(await ticketApi.event(1)).toEqual(event);
  expect(mock.mock.calls[0]).toEqual([
    '/api/events?page=1&size=20',
    expect.objectContaining({ credentials: 'same-origin', cache: 'no-store' }),
  ]);
});
it('sends fresh CSRF and exact caller key with only ticket ID on every purchase retry', async () => {
  mock
    .mockResolvedValueOnce(csrf())
    .mockResolvedValueOnce(reply(receipt, 201))
    .mockResolvedValueOnce(csrf())
    .mockResolvedValueOnce(reply(receipt));
  expect(await ticketApi.purchase(2, 'same-key')).toEqual(receipt);
  expect(await ticketApi.purchase(2, 'same-key')).toEqual(receipt);
  for (const index of [1, 3])
    expect(mock.mock.calls[index]?.[1]).toMatchObject({
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-CSRF-TOKEN': 'synthetic-token',
        'Idempotency-Key': 'same-key',
      },
      body: '{"ticketTypeId":2}',
    });
});
it('queries own orders and encodes resource IDs for detail and cancellation', async () => {
  mock
    .mockResolvedValueOnce(
      reply({ items: [order], page: 0, size: 20, totalElements: 1 }),
    )
    .mockResolvedValueOnce(reply(order))
    .mockResolvedValueOnce(csrf())
    .mockResolvedValueOnce(
      reply({
        ...order,
        status: 'CANCELLED',
        cancelledAt: '2026-12-11T12:01:00Z',
      }),
    );
  expect((await ticketApi.orders()).items).toEqual([order]);
  expect(await ticketApi.order('ORD/demo')).toEqual(order);
  expect((await ticketApi.cancel('ORD/demo')).status).toBe('CANCELLED');
  expect(mock.mock.calls[1]?.[0]).toBe('/api/orders/ORD%2Fdemo');
  expect(mock.mock.calls[3]?.[0]).toBe('/api/orders/ORD%2Fdemo/cancel');
});
it.each([401, 403, 409, 503])(
  'preserves rejection status and code but never displays server text (%i)',
  async (status) => {
    mock.mockResolvedValue(
      reply(
        {
          code: 'OUT_OF_STOCK',
          message: 'jdbc:private secret',
          requestId: 'req-demo',
        },
        status,
      ),
    );
    await expect(ticketApi.events()).rejects.toMatchObject({
      status,
      code: 'OUT_OF_STOCK',
      requestId: 'req-demo',
    });
    await expect(ticketApi.events()).rejects.not.toThrow('jdbc:private');
  },
);
it.each([
  {
    ...event,
    ticketTypes: [
      { ...event.ticketTypes[0], priceCent: Number.MAX_SAFE_INTEGER + 1 },
    ],
  },
  { ...event, observedAt: 'invalid' },
  { ...event, ticketTypes: [{ ...event.ticketTypes[0], availableStock: -1 }] },
])(
  'rejects unsafe activity data rather than inventing inventory or prices',
  async (data) => {
    mock.mockResolvedValue(reply(data));
    await expect(ticketApi.event(1)).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    });
  },
);
it('rejects malformed successful orders and network failures without claiming success', async () => {
  mock
    .mockResolvedValueOnce(reply({ ...order, status: 'UNKNOWN' }))
    .mockRejectedValueOnce(new TypeError('offline'));
  await expect(ticketApi.order('ORD-demo')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  });
  await expect(ticketApi.orders()).rejects.toMatchObject({
    status: 0,
    code: 'NETWORK_ERROR',
  });
});
it('does not send a mutation when CSRF response is invalid', async () => {
  mock.mockResolvedValue(
    reply({ headerName: 'Authorization', token: 'wrong' }),
  );
  await expect(ticketApi.purchase(2, 'key')).rejects.toMatchObject({
    code: 'INVALID_RESPONSE',
  });
  expect(mock).toHaveBeenCalledTimes(1);
});
