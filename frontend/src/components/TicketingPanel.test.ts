import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { ticketApi, TicketError, type EventView } from '../api/ticketing';
import TicketingPanel from './TicketingPanel.vue';

vi.mock('../api/ticketing', async (original) => ({
  ...(await original<typeof import('../api/ticketing')>()),
  ticketApi: {
    events: vi.fn(),
    event: vi.fn(),
    purchase: vi.fn(),
    orders: vi.fn(),
    order: vi.fn(),
    cancel: vi.fn(),
  },
}));
const event: EventView = {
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
const user = { id: 7, username: 'demo-user-1', role: 'USER' as const };
const receipt = {
  orderId: 'ORD-demo',
  ticketTypeId: 2,
  status: 'CONFIRMED' as const,
  amountCent: 19900,
};
const order = {
  ...receipt,
  userId: 7,
  createdAt: '2026-12-11T12:00:00Z',
  cancelledAt: null,
};
let wrapper: VueWrapper;
const button = (label: string) => {
  const match = wrapper.findAll('button').find((b) => b.text() === label);
  if (!match) throw new Error(`Missing button ${label}`);
  return match;
};
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(ticketApi.events).mockResolvedValue({
    items: [event],
    page: 0,
    size: 20,
    totalElements: 1,
  });
  vi.mocked(ticketApi.event).mockResolvedValue(event);
  vi.mocked(ticketApi.purchase).mockResolvedValue(receipt);
  vi.mocked(ticketApi.orders).mockResolvedValue({
    items: [order],
    page: 0,
    size: 20,
    totalElements: 1,
  });
  vi.mocked(ticketApi.order).mockResolvedValue(order);
  vi.mocked(ticketApi.cancel).mockResolvedValue({
    ...order,
    status: 'CANCELLED',
    cancelledAt: '2026-12-11T12:01:00Z',
  });
});
afterEach(() => wrapper?.unmount());
async function ready(identity: typeof user | null = user) {
  wrapper = mount(TicketingPanel, { props: { user: identity } });
  await flushPromises();
  await button('查看详情').trigger('click');
  await flushPromises();
}

it('lets visitors browse real activity details and prices while requiring login to buy', async () => {
  await ready(null);
  expect(wrapper.text()).toContain('周末音乐会');
  expect(wrapper.text()).toContain('城市剧场');
  expect(wrapper.text()).toContain('199.00');
  expect(wrapper.text()).toContain('请先登录');
  expect(
    wrapper.findAll('button').some((b) => b.text().startsWith('购买')),
  ).toBe(false);
});
it('prevents duplicate submits and shows confirmed receipt only after completion', async () => {
  let finish!: (value: typeof receipt) => void;
  vi.mocked(ticketApi.purchase).mockReturnValue(
    new Promise((resolve) => {
      finish = resolve;
    }),
  );
  await ready();
  await button('购买普通票').trigger('click');
  expect(wrapper.text()).not.toContain('购票成功');
  await button('正在购票…').trigger('click');
  expect(ticketApi.purchase).toHaveBeenCalledTimes(1);
  finish(receipt);
  await flushPromises();
  expect(wrapper.text()).toContain('购票成功');
  expect(wrapper.find('section[aria-label="购票结果"]').exists()).toBe(true);
  expect(wrapper.text()).toContain('ORD-demo');
});
it('retains the original key for uncertain retry and creates a new key only for an explicit new intent', async () => {
  vi.mocked(ticketApi.purchase)
    .mockRejectedValueOnce(new TicketError('网络失败', 0, 'NETWORK_ERROR'))
    .mockResolvedValue(receipt);
  await ready();
  await button('购买普通票').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('结果尚未确认');
  expect(wrapper.text()).not.toContain('购票成功');
  const first = vi.mocked(ticketApi.purchase).mock.calls[0];
  await button('重试原购票').trigger('click');
  await flushPromises();
  expect(vi.mocked(ticketApi.purchase).mock.calls[1]?.[1]).toBe(first?.[1]);
  await button('发起新的购票').trigger('click');
  await button('购买普通票').trigger('click');
  await flushPromises();
  expect(vi.mocked(ticketApi.purchase).mock.calls[2]?.[1]).not.toBe(first?.[1]);
});
it('never offers a new intent while the original request is still in progress', async () => {
  vi.mocked(ticketApi.purchase).mockRejectedValue(
    new TicketError('处理中', 409, 'REQUEST_IN_PROGRESS'),
  );
  await ready();
  await button('购买普通票').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('重试原购票');
  expect(wrapper.text()).not.toContain('发起新的购票');
});
it('displays business rejection and request ID without treating it as confirmation', async () => {
  vi.mocked(ticketApi.purchase).mockRejectedValue(
    new TicketError('当前票种已售罄', 409, 'OUT_OF_STOCK', 'req-demo'),
  );
  await ready();
  await button('购买普通票').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('已售罄');
  expect(wrapper.text()).toContain('req-demo');
  expect(wrapper.text()).not.toContain('购票成功');
});
it('shows closed activity as unavailable and never lets administrators buy', async () => {
  vi.mocked(ticketApi.event).mockResolvedValue({
    ...event,
    status: 'CLOSED',
    salesStatus: 'CLOSED',
    purchasable: false,
    ticketTypes: event.ticketTypes.map((t) => ({ ...t, purchasable: false })),
  });
  await ready();
  expect(button('购买普通票').attributes('disabled')).toBeDefined();
  expect(wrapper.text()).toContain('已关闭');
  await wrapper.setProps({ user: { ...user, role: 'ADMIN' } });
  await flushPromises();
  expect(
    wrapper.findAll('button').some((b) => b.text().startsWith('购买')),
  ).toBe(false);
});
it('queries own history, reads current details and cancels with persisted result', async () => {
  await ready();
  await button('我的订单').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('ORD-demo');
  await button('查看订单').trigger('click');
  await flushPromises();
  expect(ticketApi.order).toHaveBeenCalled();
  await button('取消订单').trigger('click');
  await flushPromises();
  expect(ticketApi.cancel).toHaveBeenCalledWith(
    'ORD-demo',
    expect.any(AbortSignal),
  );
  expect(wrapper.text()).toContain('已取消');
  expect(wrapper.text()).toContain('2026');
});
it('keeps cancellation outcome unknown on network failure and retries the same order', async () => {
  vi.mocked(ticketApi.cancel)
    .mockRejectedValueOnce(new TicketError('网络失败', 0, 'NETWORK_ERROR'))
    .mockResolvedValue({
      ...order,
      status: 'CANCELLED',
      cancelledAt: '2026-12-11T12:01:00Z',
    });
  await ready();
  await button('我的订单').trigger('click');
  await flushPromises();
  await button('取消订单').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('取消结果尚未确认');
  await button('重试取消').trigger('click');
  await flushPromises();
  expect(vi.mocked(ticketApi.cancel).mock.calls.map((c) => c[0])).toEqual([
    'ORD-demo',
    'ORD-demo',
  ]);
  expect(wrapper.text()).toContain('已取消');
});
it('renders empty and failed lists distinctly and can retry loading', async () => {
  vi.mocked(ticketApi.events)
    .mockRejectedValueOnce(
      new TicketError('服务不可用', 503, 'DEPENDENCY_UNAVAILABLE'),
    )
    .mockResolvedValue({ items: [], page: 0, size: 20, totalElements: 0 });
  wrapper = mount(TicketingPanel, { props: { user: null } });
  await flushPromises();
  expect(wrapper.text()).toContain('服务不可用');
  expect(wrapper.text()).not.toContain('暂无活动');
  await button('刷新活动').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('暂无活动');
});
it('signals session expiry and aborts pending work when unmounted', async () => {
  vi.mocked(ticketApi.purchase).mockRejectedValue(
    new TicketError('会话已失效', 401, 'UNAUTHENTICATED'),
  );
  await ready();
  await button('购买普通票').trigger('click');
  await flushPromises();
  expect(wrapper.emitted('expired')).toHaveLength(1);
  const signal = vi.mocked(ticketApi.events).mock.calls[0]?.[1];
  wrapper.unmount();
  expect(signal?.aborted).toBe(true);
});
