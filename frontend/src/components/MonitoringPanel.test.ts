import LoadPanel from './LoadPanel.vue';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import {
  monitoringApi,
  MonitoringError,
  type Diagnostics,
  type Statistics,
} from '../api/monitoring';
import { diagnostics, statistics } from '../test/monitoring-fixtures';
import MonitoringPanel from './MonitoringPanel.vue';
vi.mock('../api/monitoring', async (original) => ({
  ...(await original<typeof import('../api/monitoring')>()),
  monitoringApi: { diagnostics: vi.fn(), statistics: vi.fn() },
}));
let wrapper: VueWrapper;
const button = (name: string) => {
  const found = wrapper.findAll('button').find((b) => b.text() === name);
  if (!found) throw new Error(`Missing button ${name}`);
  return found;
};
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(monitoringApi.diagnostics).mockResolvedValue(
    structuredClone(diagnostics),
  );
  vi.mocked(monitoringApi.statistics).mockResolvedValue(
    structuredClone(statistics),
  );
});
afterEach(() => wrapper?.unmount());
async function ready() {
  wrapper = mount(MonitoringPanel);
  await flushPromises();
}
it('shows observed values, measurement windows, rates and explicit unavailable P95', async () => {
  await ready();
  expect(wrapper.get('[data-testid="metric-requests"]').text()).toBe('10');
  expect(wrapper.get('[data-testid="metric-new-orders"]').text()).toBe('3');
  expect(wrapper.get('[data-testid="metric-replays"]').text()).toBe('1');
  expect(wrapper.get('[data-testid="metric-success-rate"]').text()).toBe(
    '50.00%',
  );
  expect(wrapper.get('[data-testid="metric-new-rate"]').text()).toBe('0.05');
  expect(wrapper.get('[data-testid="metric-mean-latency"]').text()).toBe(
    '10.00 ms',
  );
  expect(wrapper.get('[data-testid="stat-confirmed"]').text()).toBe('3');
  expect(wrapper.text()).toContain('包含重放');
  expect(wrapper.text()).toContain('北京时间');
  expect(wrapper.text()).toContain('P95 暂未采集');
  expect(
    wrapper
      .findAll('time')
      .some(
        (time) =>
          time.attributes('datetime') === diagnostics.purchase.startedAt,
      ),
  ).toBe(true);
});
it('keeps unavailable pool values distinct from zero and reports database access down', async () => {
  const data = structuredClone(diagnostics);
  data.health.database = 'DOWN';
  data.health.status = 'DOWN';
  data.pool = {
    ...data.pool,
    available: false,
    active: null,
    idle: null,
    max: null,
    waiting: null,
    unavailableReason: 'POOL_CLOSED',
  };
  vi.mocked(monitoringApi.diagnostics).mockResolvedValue(data);
  await ready();
  expect(wrapper.text()).toContain('数据库访问：不可用');
  expect(wrapper.text()).toContain('连接池已关闭');
  expect(wrapper.find('[data-testid="pool-active"]').exists()).toBe(false);
});
it('shows unknown success and latency when there are no completed samples', async () => {
  const data = structuredClone(diagnostics);
  Object.assign(data.purchase, {
    requests: 0,
    newOrders: 0,
    replays: 0,
    businessRejections: 0,
    inProgressResponses: 0,
    systemFailures: 0,
    inFlight: 0,
    latencyCount: 0,
    totalLatencyMillis: 0,
    maxLatencyMillis: 0,
    successRate: null,
    rejectionReasons: {},
  });
  vi.mocked(monitoringApi.diagnostics).mockResolvedValue(data);
  await ready();
  expect(wrapper.get('[data-testid="metric-success-rate"]').text()).toBe(
    '暂无可计算成功率',
  );
  expect(wrapper.get('[data-testid="metric-mean-latency"]').text()).toBe(
    '尚无延迟样本',
  );
});
it('applies ID intersection filters, pages and clears filters without changing diagnostic counters', async () => {
  await ready();
  await wrapper.get('#monitor-event-id').setValue('1');
  await wrapper.get('#monitor-ticket-id').setValue('2');
  vi.mocked(monitoringApi.statistics).mockResolvedValue({
    ...structuredClone(statistics),
    totalElements: 21,
  });
  await button('应用筛选').trigger('click');
  await flushPromises();
  expect(monitoringApi.statistics).toHaveBeenLastCalledWith(
    { eventId: 1, ticketTypeId: 2, page: 0, size: 20 },
    expect.any(AbortSignal),
  );
  vi.mocked(monitoringApi.statistics).mockResolvedValue({
    ...structuredClone(statistics),
    page: 1,
    totalElements: 21,
  });
  await button('统计下一页').trigger('click');
  await flushPromises();
  expect(monitoringApi.statistics).toHaveBeenLastCalledWith(
    { eventId: 1, ticketTypeId: 2, page: 1, size: 20 },
    expect.any(AbortSignal),
  );
  expect(button('统计下一页').attributes('disabled')).toBeDefined();
  await button('清空筛选').trigger('click');
  await flushPromises();
  expect(monitoringApi.statistics).toHaveBeenLastCalledWith(
    { page: 0, size: 20 },
    expect.any(AbortSignal),
  );
  expect(monitoringApi.diagnostics).toHaveBeenCalledTimes(1);
});
it('rejects invalid filter input without issuing a query or retaining misleading totals', async () => {
  await ready();
  await wrapper.get('#monitor-event-id').setValue('1 OR 1=1');
  await button('应用筛选').trigger('click');
  await flushPromises();
  expect(monitoringApi.statistics).toHaveBeenCalledTimes(1);
  expect(wrapper.text()).toContain('请输入合法的活动或票种 ID');
  expect(wrapper.find('[data-testid="stat-confirmed"]').exists()).toBe(false);
});
it('identifies the applied filter separately from unsubmitted form edits', async () => {
  await ready();
  expect(wrapper.text()).toContain('当前筛选：全部活动');
  await wrapper.get('#monitor-event-id').setValue('99');
  expect(wrapper.text()).toContain('当前筛选：全部活动');
  expect(monitoringApi.statistics).toHaveBeenCalledTimes(1);
});
it('clears old runtime readings when refresh fails but retains separately successful statistics', async () => {
  await ready();
  vi.mocked(monitoringApi.diagnostics).mockRejectedValue(
    new MonitoringError('诊断服务暂不可用', 503, 'DIAGNOSTICS_UNAVAILABLE'),
  );
  await button('刷新监控').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('诊断服务暂不可用');
  expect(wrapper.find('[data-testid="metric-requests"]').exists()).toBe(false);
  expect(wrapper.get('[data-testid="stat-confirmed"]').text()).toBe('3');
});
it('does not label failed statistics as empty inventory or preserve previous totals', async () => {
  await ready();
  vi.mocked(monitoringApi.statistics).mockRejectedValue(
    new MonitoringError('统计服务暂不可用', 503, 'DIAGNOSTICS_UNAVAILABLE'),
  );
  await button('刷新监控').trigger('click');
  await flushPromises();
  expect(wrapper.find('[data-testid="stat-confirmed"]').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('暂无匹配票种');
  expect(wrapper.text()).toContain('统计服务暂不可用');
});
it('renders genuine empty statistics with both paging directions disabled', async () => {
  vi.mocked(monitoringApi.statistics).mockResolvedValue({
    ...structuredClone(statistics),
    items: [],
    totalElements: 0,
    totals: {
      totalStock: 0,
      availableStock: 0,
      confirmedOrders: 0,
      cancelledOrders: 0,
    },
  });
  await ready();
  expect(wrapper.text()).toContain('暂无匹配票种');
  expect(wrapper.get('[data-testid="stat-confirmed"]').text()).toBe('0');
  expect(button('统计上一页').attributes('disabled')).toBeDefined();
  expect(button('统计下一页').attributes('disabled')).toBeDefined();
});
it('emits session expiry once and clears all privileged data', async () => {
  await ready();
  vi.mocked(monitoringApi.diagnostics).mockRejectedValue(
    new MonitoringError('会话已失效', 401, 'UNAUTHENTICATED'),
  );
  await button('刷新监控').trigger('click');
  await flushPromises();
  expect(wrapper.emitted('expired')).toHaveLength(1);
  expect(wrapper.find('[data-testid="stat-confirmed"]').exists()).toBe(false);
  expect(wrapper.find('[data-testid="metric-requests"]').exists()).toBe(false);
});
it('clears all privileged data on forbidden responses and stops further reads', async () => {
  await ready();
  vi.mocked(monitoringApi.statistics).mockRejectedValue(
    new MonitoringError('无监控权限', 403, 'FORBIDDEN'),
  );
  await button('刷新监控').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('无监控权限');
  expect(wrapper.find('[data-testid="metric-requests"]').exists()).toBe(false);
  expect(button('刷新监控').attributes('disabled')).toBeDefined();
});
it('prevents duplicate refreshes and aborts pending requests on unmount without late expiry events', async () => {
  let resolveDiagnostic!: (value: Diagnostics) => void;
  let resolveStatistics!: (value: Statistics) => void;
  vi.mocked(monitoringApi.diagnostics).mockImplementation(
    () =>
      new Promise((resolve) => {
        resolveDiagnostic = resolve;
      }),
  );
  vi.mocked(monitoringApi.statistics).mockImplementation(
    () =>
      new Promise((resolve) => {
        resolveStatistics = resolve;
      }),
  );
  wrapper = mount(MonitoringPanel);
  await flushPromises();
  expect(wrapper.text()).toContain('正在读取');
  await button('刷新监控').trigger('click');
  expect(monitoringApi.diagnostics).toHaveBeenCalledTimes(1);
  const signal = vi.mocked(monitoringApi.diagnostics).mock.calls[0]![0]!;
  wrapper.unmount();
  expect(signal.aborted).toBe(true);
  resolveDiagnostic(diagnostics);
  resolveStatistics(statistics);
  await flushPromises();
  expect(wrapper.emitted('expired')).toBeUndefined();
});
it('shows persisted inconsistency explicitly rather than changing values to balance inventory', async () => {
  const data = structuredClone(statistics);
  data.items[0]!.availableStock = 6;
  data.totals.availableStock = 6;
  vi.mocked(monitoringApi.statistics).mockResolvedValue(data);
  await ready();
  expect(wrapper.text()).toContain('库存与确认订单不一致');
  expect(wrapper.get('[data-testid="stat-available"]').text()).toBe('6');
});

it('includes the isolated load observer inside administrator monitoring', async () => {
  await ready();
  expect(wrapper.findComponent(LoadPanel).exists()).toBe(true);
});
