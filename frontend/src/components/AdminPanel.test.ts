import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ticketApi, TicketError, type EventView } from '../api/ticketing';
import AdminPanel from './AdminPanel.vue';
vi.mock('../api/ticketing', async (original) => ({
  ...(await original<typeof import('../api/ticketing')>()),
  ticketApi: {
    adminEvents: vi.fn(),
    createEvent: vi.fn(),
    editEvent: vi.fn(),
    addTicket: vi.fn(),
    editTicket: vi.fn(),
    publish: vi.fn(),
    close: vi.fn(),
  },
}));
const draft: EventView = {
  id: 1,
  name: '音乐会',
  description: '演出',
  location: '剧场',
  eventStartsAt: '2027-01-03T12:00:00Z',
  saleStartsAt: '2026-12-01T12:00:00Z',
  saleEndsAt: '2027-01-02T12:00:00Z',
  status: 'DRAFT',
  salesStatus: 'DRAFT',
  purchasable: false,
  observedAt: '2026-12-11T12:00:00Z',
  ticketTypes: [
    {
      id: 2,
      eventId: 1,
      name: '普通票',
      priceCent: 19900,
      totalStock: 10,
      availableStock: 10,
      purchasable: false,
    },
  ],
};
let wrapper: VueWrapper;
const button = (name: string) => {
  const result = wrapper.findAll('button').find((b) => b.text() === name);
  if (!result) throw new Error(`Missing button ${name}`);
  return result;
};
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(ticketApi.adminEvents).mockResolvedValue({
    items: [structuredClone(draft)],
    page: 0,
    size: 20,
    totalElements: 1,
  });
  vi.mocked(ticketApi.createEvent).mockResolvedValue(draft);
  vi.mocked(ticketApi.editEvent).mockResolvedValue({
    ...draft,
    name: '更新活动',
  });
  vi.mocked(ticketApi.addTicket).mockResolvedValue({
    id: 3,
    eventId: 1,
    name: 'VIP',
    priceCent: 39900,
    totalStock: 5,
    availableStock: 5,
    purchasable: false,
  });
  vi.mocked(ticketApi.editTicket).mockResolvedValue({
    ...draft.ticketTypes[0]!,
    name: '更新票种',
  });
  vi.mocked(ticketApi.publish).mockResolvedValue({
    ...draft,
    status: 'PUBLISHED',
    salesStatus: 'ON_SALE',
  });
  vi.mocked(ticketApi.close).mockResolvedValue({
    ...draft,
    status: 'CLOSED',
    salesStatus: 'CLOSED',
  });
});
afterEach(() => wrapper?.unmount());
async function ready() {
  wrapper = mount(AdminPanel);
  await flushPromises();
}
it('creates a draft from labeled fields with explicit Beijing time conversion', async () => {
  await ready();
  await wrapper.get('#admin-event-name').setValue('新活动');
  await wrapper.get('#admin-description').setValue('说明');
  await wrapper.get('#admin-location').setValue('剧场');
  await wrapper.get('#admin-event-start').setValue('2027-01-03T20:00');
  await wrapper.get('#admin-sale-start').setValue('2026-12-01T20:00');
  await wrapper.get('#admin-sale-end').setValue('2027-01-02T20:00');
  await wrapper.get('form[aria-label="活动表单"]').trigger('submit');
  await flushPromises();
  expect(ticketApi.createEvent).toHaveBeenCalledWith(
    {
      name: '新活动',
      description: '说明',
      location: '剧场',
      eventStartsAt: '2027-01-03T12:00:00.000Z',
      saleStartsAt: '2026-12-01T12:00:00.000Z',
      saleEndsAt: '2027-01-02T12:00:00.000Z',
    },
    expect.any(AbortSignal),
  );
  expect(wrapper.text()).toContain('草稿已保存');
});
it('edits drafts and adds and edits integer-priced ticket definitions before publishing', async () => {
  await ready();
  await button('管理此活动').trigger('click');
  await wrapper.get('#admin-event-name').setValue('更新活动');
  await wrapper.get('form[aria-label="活动表单"]').trigger('submit');
  await flushPromises();
  expect(ticketApi.editEvent).toHaveBeenCalledWith(
    1,
    expect.objectContaining({ name: '更新活动' }),
    expect.any(AbortSignal),
  );
  await wrapper.get('#admin-ticket-name').setValue('VIP');
  await wrapper.get('#admin-ticket-price').setValue('39900');
  await wrapper.get('#admin-ticket-stock').setValue('5');
  await wrapper.get('form[aria-label="票种表单"]').trigger('submit');
  await flushPromises();
  expect(ticketApi.addTicket).toHaveBeenCalledWith(
    1,
    { name: 'VIP', priceCent: 39900, totalStock: 5 },
    expect.any(AbortSignal),
  );
  await wrapper
    .findAll('button')
    .find((b) => b.text() === '编辑票种')!
    .trigger('click');
  await wrapper.get('#admin-ticket-name').setValue('更新票种');
  await wrapper.get('form[aria-label="票种表单"]').trigger('submit');
  await flushPromises();
  expect(ticketApi.editTicket).toHaveBeenCalledWith(
    1,
    2,
    expect.objectContaining({ name: '更新票种' }),
    expect.any(AbortSignal),
  );
});
it('publishes and closes only after confirmed responses and freezes published fields', async () => {
  await ready();
  await button('管理此活动').trigger('click');
  await button('发布活动').trigger('click');
  await flushPromises();
  expect(wrapper.get('#admin-event-name').attributes('disabled')).toBeDefined();
  expect(wrapper.text()).toContain('已发布');
  await button('关闭活动').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('已关闭');
  expect(ticketApi.close).toHaveBeenCalledWith(1, expect.any(AbortSignal));
});
it('blocks uncertain create retries until the administrator refreshes and checks the list', async () => {
  vi.mocked(ticketApi.createEvent).mockRejectedValue(
    new TicketError('网络失败', 0, 'NETWORK_ERROR'),
  );
  await ready();
  await wrapper.get('#admin-event-name').setValue('活动');
  await wrapper.get('#admin-location').setValue('剧场');
  await wrapper.get('#admin-event-start').setValue('2027-01-03T20:00');
  await wrapper.get('#admin-sale-start').setValue('2026-12-01T20:00');
  await wrapper.get('#admin-sale-end').setValue('2027-01-02T20:00');
  await wrapper.get('form[aria-label="活动表单"]').trigger('submit');
  await flushPromises();
  expect(wrapper.text()).toContain('结果尚未确认');
  expect(wrapper.text()).not.toContain('草稿已保存');
  expect(button('创建草稿').attributes('disabled')).toBeDefined();
  await button('刷新管理列表').trigger('click');
  await flushPromises();
  expect(button('创建草稿').attributes('disabled')).toBeUndefined();
});
it('shows server rejection and session expiry without claiming a completed write', async () => {
  vi.mocked(ticketApi.publish).mockRejectedValue(
    new TicketError(
      '请先配置至少一个有效票种',
      409,
      'NO_VALID_TICKET_TYPE',
      'req-demo',
    ),
  );
  await ready();
  await button('管理此活动').trigger('click');
  await button('发布活动').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('req-demo');
  expect(wrapper.text()).not.toContain('活动已发布');
  vi.mocked(ticketApi.adminEvents).mockRejectedValue(
    new TicketError('会话已失效', 401, 'UNAUTHENTICATED'),
  );
  await button('刷新管理列表').trigger('click');
  await flushPromises();
  expect(wrapper.emitted('expired')).toHaveLength(1);
});
