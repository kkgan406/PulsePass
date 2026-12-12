import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import App from './App.vue';
import MonitoringPanel from './components/MonitoringPanel.vue';
import { authApi, type AuthUser } from './api/auth';
vi.mock('./api/auth', async (original) => ({
  ...(await original<typeof import('./api/auth')>()),
  authApi: { currentUser: vi.fn(), login: vi.fn(), logout: vi.fn() },
}));
vi.mock('./components/TicketingPanel.vue', () => ({
  default: { template: '<section />' },
}));
vi.mock('./components/AdminPanel.vue', () => ({
  default: { template: '<section />' },
}));
vi.mock('./components/MonitoringPanel.vue', () => ({
  default: {
    name: 'MonitoringPanel',
    emits: ['expired'],
    template: '<section aria-label="运行监控">监控区域</section>',
  },
}));
let wrapper: VueWrapper;
const admin: AuthUser = { id: 1, username: 'demo-admin', role: 'ADMIN' };
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(authApi.currentUser).mockResolvedValue(admin);
  vi.mocked(authApi.logout).mockResolvedValue(undefined);
});
afterEach(() => wrapper?.unmount());
it.each([null, { id: 2, username: 'user', role: 'USER' as const }, admin])(
  'mounts monitoring only for a trusted admin: %j',
  async (user) => {
    vi.mocked(authApi.currentUser).mockResolvedValue(user);
    wrapper = mount(App);
    await flushPromises();
    expect(wrapper.findComponent(MonitoringPanel).exists()).toBe(
      user?.role === 'ADMIN',
    );
  },
);
it('removes privileged monitoring when the administrator logs out', async () => {
  wrapper = mount(App);
  await flushPromises();
  expect(wrapper.findComponent(MonitoringPanel).exists()).toBe(true);
  await wrapper
    .findAll('button')
    .find((b) => b.text() === '退出登录')!
    .trigger('click');
  await flushPromises();
  expect(wrapper.findComponent(MonitoringPanel).exists()).toBe(false);
});
it('rechecks server identity on monitor expiry and removes monitoring after role change', async () => {
  wrapper = mount(App);
  await flushPromises();
  vi.mocked(authApi.currentUser).mockResolvedValue({
    id: 2,
    username: 'user',
    role: 'USER',
  });
  wrapper.getComponent(MonitoringPanel).vm.$emit('expired');
  await flushPromises();
  expect(authApi.currentUser).toHaveBeenCalledTimes(2);
  expect(wrapper.findComponent(MonitoringPanel).exists()).toBe(false);
});
