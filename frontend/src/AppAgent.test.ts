import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import App from './App.vue';
import AgentPanel from './components/AgentPanel.vue';
import MonitoringPanel from './components/MonitoringPanel.vue';
import { authApi, type AuthUser } from './api/auth';
import { agentApi, AgentError, type AgentAnswer } from './api/agent';
import { agentAnswer, requestId, executionId } from './test/agent-fixtures';
vi.mock('./api/auth', async (original) => ({
  ...(await original<typeof import('./api/auth')>()),
  authApi: { currentUser: vi.fn(), login: vi.fn(), logout: vi.fn() },
}));
vi.mock('./api/agent', async (original) => ({
  ...(await original<typeof import('./api/agent')>()),
  agentApi: { ask: vi.fn() },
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
    template: '<section />',
  },
}));
const admin: AuthUser = { id: 1, username: 'admin', role: 'ADMIN' };
const user: AuthUser = { id: 2, username: 'user', role: 'USER' };
let wrapper: VueWrapper;
const reply = () => ({ ...agentAnswer(), requestId }) as AgentAnswer;
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(authApi.currentUser).mockResolvedValue(admin);
  vi.mocked(authApi.logout).mockResolvedValue(undefined);
  vi.mocked(agentApi.ask).mockResolvedValue(reply());
});
afterEach(() => wrapper?.unmount());
async function ready() {
  wrapper = mount(App);
  await flushPromises();
}
async function ask() {
  const panel = wrapper.getComponent(AgentPanel);
  await panel.get('textarea').setValue('私有问题');
  await panel.get('form').trigger('submit');
}

it.each([null, user, admin])(
  'mounts the workbench only for trusted server ADMIN: %j',
  async (identity) => {
    vi.mocked(authApi.currentUser).mockResolvedValue(identity);
    await ready();
    expect(wrapper.findComponent(AgentPanel).exists()).toBe(
      identity?.role === 'ADMIN',
    );
    expect(agentApi.ask).not.toHaveBeenCalled();
  },
);
it('destroys pending private requests on logout and does not restore them for a later USER', async () => {
  let resolve!: (value: AgentAnswer) => void;
  vi.mocked(agentApi.ask).mockReturnValue(
    new Promise((done) => {
      resolve = done;
    }),
  );
  await ready();
  await ask();
  const signal = vi.mocked(agentApi.ask).mock.calls[0]![1]!;
  await wrapper
    .findAll('button')
    .find((button) => button.text() === '退出登录')!
    .trigger('click');
  await flushPromises();
  expect(signal.aborted).toBe(true);
  expect(wrapper.findComponent(AgentPanel).exists()).toBe(false);
  resolve(reply());
  await flushPromises();
  expect(wrapper.text()).not.toContain(executionId);
  vi.mocked(authApi.login).mockResolvedValue(user);
  await wrapper.get('input[name="username"]').setValue('user');
  await wrapper.get('input[name="password"]').setValue('synthetic-password');
  await wrapper.get('form').trigger('submit');
  await flushPromises();
  expect(wrapper.findComponent(AgentPanel).exists()).toBe(false);
  expect(wrapper.text()).not.toContain('私有问题');
});
it('rechecks trusted identity on Agent 401 and removes the workbench after role change', async () => {
  await ready();
  await ask();
  await flushPromises();
  expect(wrapper.text()).toContain(executionId);
  vi.mocked(authApi.currentUser).mockResolvedValue(user);
  vi.mocked(agentApi.ask).mockRejectedValue(
    new AgentError('会话已失效', 401, 'UNAUTHENTICATED'),
  );
  await ask();
  await flushPromises();
  expect(authApi.currentUser).toHaveBeenCalledTimes(2);
  expect(wrapper.findComponent(AgentPanel).exists()).toBe(false);
  expect(wrapper.text()).not.toContain(executionId);
});
it('clears the question and answer when identity checking replaces one administrator with another', async () => {
  await ready();
  await ask();
  await flushPromises();
  const old = wrapper.getComponent(AgentPanel).vm;
  await wrapper.getComponent(AgentPanel).get('textarea').setValue('旧账号草稿');
  vi.mocked(authApi.currentUser).mockResolvedValue({
    id: 9,
    username: 'second-admin',
    role: 'ADMIN',
  });
  wrapper.getComponent(MonitoringPanel).vm.$emit('expired');
  await flushPromises();
  expect(wrapper.getComponent(AgentPanel).vm).not.toBe(old);
  expect(wrapper.getComponent(AgentPanel).get('textarea').element.value).toBe(
    '',
  );
  expect(wrapper.text()).not.toContain(executionId);
  expect(wrapper.text()).not.toContain('旧账号草稿');
});
