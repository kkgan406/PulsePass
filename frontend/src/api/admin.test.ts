import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ticketApi, type EventInput } from './ticketing';
const mock = vi.fn<typeof fetch>();
const event = {
  id: 1,
  name: '活动',
  description: '',
  location: '剧场',
  eventStartsAt: '2027-01-03T12:00:00Z',
  saleStartsAt: '2026-12-01T12:00:00Z',
  saleEndsAt: '2027-01-02T12:00:00Z',
  status: 'DRAFT',
  salesStatus: 'DRAFT',
  purchasable: false,
  observedAt: '2026-12-11T12:00:00Z',
  ticketTypes: [],
};
const input: EventInput = {
  name: event.name,
  description: '',
  location: event.location,
  eventStartsAt: event.eventStartsAt,
  saleStartsAt: event.saleStartsAt,
  saleEndsAt: event.saleEndsAt,
};
const reply = (data: unknown) => new Response(JSON.stringify(data));
beforeEach(() => {
  vi.stubGlobal('fetch', mock);
  mock.mockReset();
});
afterEach(() => vi.unstubAllGlobals());
it('loads admin pages and sends create and patch to fixed protected paths with CSRF', async () => {
  mock.mockResolvedValueOnce(
    reply({ items: [event], page: 0, size: 20, totalElements: 1 }),
  );
  expect((await ticketApi.adminEvents()).items).toEqual([event]);
  mock
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(reply(event));
  expect(await ticketApi.createEvent(input)).toEqual(event);
  mock
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(reply(event));
  await ticketApi.editEvent(1, input);
  expect(mock.mock.calls[2]).toEqual([
    '/api/admin/events',
    expect.objectContaining({ method: 'POST', body: JSON.stringify(input) }),
  ]);
  expect(mock.mock.calls[4]).toEqual([
    '/api/admin/events/1',
    expect.objectContaining({ method: 'PATCH' }),
  ]);
});
it('adds and edits ticket definitions with integer cents and matching parent event', async () => {
  const input = { name: '普通票', priceCent: 19900, totalStock: 10 };
  const result = {
    ...input,
    id: 2,
    eventId: 1,
    availableStock: 10,
    purchasable: false,
  };
  mock
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(reply(result))
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(reply(result));
  expect(await ticketApi.addTicket(1, input)).toEqual(result);
  await ticketApi.editTicket(1, 2, input);
  expect(mock.mock.calls[1]?.[0]).toBe('/api/admin/events/1/ticket-types');
  expect(mock.mock.calls[3]).toEqual([
    '/api/admin/events/1/ticket-types/2',
    expect.objectContaining({ method: 'PATCH', body: JSON.stringify(input) }),
  ]);
});
it('validates published and closed responses rather than inventing transition success', async () => {
  mock
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(
      reply({ ...event, status: 'PUBLISHED', salesStatus: 'ON_SALE' }),
    )
    .mockResolvedValueOnce(
      reply({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' }),
    )
    .mockResolvedValueOnce(
      reply({ ...event, status: 'CLOSED', salesStatus: 'CLOSED' }),
    );
  expect((await ticketApi.publish(1)).status).toBe('PUBLISHED');
  expect((await ticketApi.close(1)).status).toBe('CLOSED');
  expect(mock.mock.calls[1]?.[0]).toBe('/api/admin/events/1/publish');
  expect(mock.mock.calls[3]?.[0]).toBe('/api/admin/events/1/close');
});
