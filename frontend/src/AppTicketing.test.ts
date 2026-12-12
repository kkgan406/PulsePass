import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import App from './App.vue';
import TicketingPanel from './components/TicketingPanel.vue';
import AdminPanel from './components/AdminPanel.vue';
import { authApi } from './api/auth';
import { ticketApi } from './api/ticketing';
vi.mock('./components/MonitoringPanel.vue', () => ({
  default: { template: '<section />' },
}));
vi.mock('./api/auth', async (original) => ({
  ...(await original<typeof import('./api/auth')>()),
  authApi: { currentUser: vi.fn(), login: vi.fn(), logout: vi.fn() },
}));
vi.mock('./api/ticketing', async (original) => ({
  ...(await original<typeof import('./api/ticketing')>()),
  ticketApi: { events: vi.fn() },
}));
vi.mock('./components/AdminPanel.vue', () => ({
  default: { template: '<section aria-label="活动管理">管理区域</section>' },
}));
let wrapper: VueWrapper;
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(authApi.currentUser).mockResolvedValue(null);
  vi.mocked(ticketApi.events).mockResolvedValue({
    items: [],
    page: 0,
    size: 20,
    totalElements: 0,
  });
});
afterEach(() => wrapper?.unmount());
it('mounts management only for a server-authenticated administrator', async () => {
  vi.mocked(authApi.currentUser).mockResolvedValue({
    id: 1,
    username: 'demo-admin',
    role: 'ADMIN',
  });
  wrapper = mount(App);
  await flushPromises();
  expect(wrapper.findComponent(AdminPanel).exists()).toBe(true);
  wrapper.unmount();
  vi.mocked(authApi.currentUser).mockResolvedValue({
    id: 7,
    username: 'demo-user-1',
    role: 'USER',
  });
  wrapper = mount(App);
  await flushPromises();
  expect(wrapper.findComponent(AdminPanel).exists()).toBe(false);
});
it('integrates public browsing with login and clears account-scoped ticketing state at logout', async () => {
  wrapper = mount(App);
  await flushPromises();
  expect(wrapper.text()).toContain('发现活动');
  const user = { id: 7, username: 'demo-user-1', role: 'USER' as const };
  vi.mocked(authApi.login).mockResolvedValue(user);
  await wrapper.get('input[name="username"]').setValue('demo-user-1');
  await wrapper.get('input[name="password"]').setValue('synthetic');
  await wrapper.get('form').trigger('submit');
  await flushPromises();
  expect(wrapper.getComponent(TicketingPanel).props('user')).toEqual(user);
  const privatePanel = wrapper.getComponent(TicketingPanel).vm;
  await wrapper
    .findAll('button')
    .find((b) => b.text() === '退出登录')!
    .trigger('click');
  await flushPromises();
  expect(wrapper.getComponent(TicketingPanel).props('user')).toBeNull();
  expect(wrapper.getComponent(TicketingPanel).vm).not.toBe(privatePanel);
});
