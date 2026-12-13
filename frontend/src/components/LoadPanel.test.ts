import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { loadApi } from '../api/load';
import { loadState } from '../test/load-fixtures';
import { MonitoringError } from '../api/monitoring';
import LoadPanel from './LoadPanel.vue';
vi.mock('../api/load', () => ({ loadApi: { state: vi.fn() } }));
let wrapper: VueWrapper;
beforeEach(() => {
  vi.useFakeTimers();
  vi.mocked(loadApi.state)
    .mockReset()
    .mockResolvedValue(structuredClone(loadState));
});
afterEach(() => {
  wrapper?.unmount();
  vi.useRealTimers();
});
async function ready() {
  wrapper = mount(LoadPanel);
  await flushPromises();
}
it('shows isolated source, actual counts and unknown measured values', async () => {
  await ready();
  expect(wrapper.text()).toContain('独立测试库');
  expect(wrapper.get('[data-testid="load-new-orders"]').text()).toBe('7');
  expect(wrapper.text()).toContain('尚未取得');
  expect(wrapper.find('svg[aria-label="压测累计新成交趋势"]').exists()).toBe(
    true,
  );
});
it('polls changed counts, resets the trend for a new run and cancels on unmount', async () => {
  await ready();
  const signal = vi.mocked(loadApi.state).mock.calls[0]![0]!;
  const next = structuredClone(loadState);
  next.snapshot!.counts.NEW_ORDER = 12;
  next.snapshot!.observedAt = '2026-12-13T07:00:02Z';
  vi.mocked(loadApi.state).mockResolvedValue(next);
  await vi.advanceTimersByTimeAsync(2000);
  await flushPromises();
  expect(wrapper.get('[data-testid="load-new-orders"]').text()).toBe('12');
  expect(wrapper.text()).toContain('2 次观测');
  next.snapshot!.runId = 'de775882-14f4-45cf-9d25-a6e805a43b97';
  vi.mocked(loadApi.state).mockResolvedValue(structuredClone(next));
  await vi.advanceTimersByTimeAsync(2000);
  await flushPromises();
  expect(wrapper.text()).toContain('1 次观测');
  wrapper.unmount();
  expect(signal.aborted).toBe(true);
  const count = vi.mocked(loadApi.state).mock.calls.length;
  await vi.advanceTimersByTimeAsync(4000);
  expect(loadApi.state).toHaveBeenCalledTimes(count);
});
it('shows measured P95 and RPS from the archived measurement only', async () => {
  const value = structuredClone(loadState);
  value.snapshot!.status = 'PASS';
  value.snapshot!.measured = {
    p95Millis: 12.5,
    totalRps: 20,
    uniqueNewOrders: 5,
  };
  vi.mocked(loadApi.state).mockResolvedValue(value);
  await ready();
  expect(wrapper.text()).toContain('测试通过');
  expect(wrapper.get('[data-testid="load-p95"]').text()).toBe('12.5 ms');
  expect(wrapper.get('[data-testid="load-rps"]').text()).toBe('20');
});
it('labels stopped updates and failed runs without displaying success', async () => {
  const value = structuredClone(loadState);
  value.stale = true;
  vi.mocked(loadApi.state).mockResolvedValue(value);
  await ready();
  expect(wrapper.text()).toContain('状态已停止更新');
  value.snapshot!.status = 'FAIL';
  value.snapshot!.failureCode = 'MAVEN_FAILED';
  value.stale = false;
  await vi.advanceTimersByTimeAsync(2000);
  await flushPromises();
  expect(wrapper.text()).toContain('测试失败');
  expect(wrapper.text()).toContain('构建或测试执行失败');
});
it('keeps previous values on network failure but marks them old', async () => {
  await ready();
  vi.mocked(loadApi.state).mockRejectedValue(new Error('network'));
  await vi.advanceTimersByTimeAsync(2000);
  await flushPromises();
  expect(wrapper.text()).toContain('已有数值仅为先前观测');
  expect(wrapper.get('[data-testid="load-new-orders"]').text()).toBe('7');
});
it('shows no run without zero metrics', async () => {
  vi.mocked(loadApi.state).mockResolvedValue({
    available: false,
    stale: false,
    reason: 'NO_RUN',
    snapshot: null,
  });
  await ready();
  expect(wrapper.text()).toContain('尚未运行压测');
  expect(wrapper.find('[data-testid="load-new-orders"]').exists()).toBe(false);
});
it.each([401, 403])(
  'clears data and stops polling after %i',
  async (status) => {
    await ready();
    vi.mocked(loadApi.state).mockRejectedValue(
      new MonitoringError('denied', status, 'DENIED'),
    );
    await vi.advanceTimersByTimeAsync(2000);
    await flushPromises();
    expect(wrapper.find('[data-testid="load-new-orders"]').exists()).toBe(
      false,
    );
    expect(!!wrapper.emitted('expired')).toBe(status === 401);
    const count = vi.mocked(loadApi.state).mock.calls.length;
    await vi.advanceTimersByTimeAsync(4000);
    expect(loadApi.state).toHaveBeenCalledTimes(count);
  },
);
