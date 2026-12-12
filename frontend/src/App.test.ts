import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { authApi, AuthError, type AuthUser } from './api/auth';
import App from './App.vue';

vi.mock('./components/AgentPanel.vue', () => ({
  default: { template: '<section />' },
}));

vi.mock('./components/MonitoringPanel.vue', () => ({
  default: { template: '<section />' },
}));

vi.mock('./components/AdminPanel.vue', () => ({
  default: { template: '<section />' },
}));

vi.mock('./components/TicketingPanel.vue', () => ({
  default: { template: '<section />' },
}));

vi.mock('./api/auth', async (original) => {
  const actual = await original<typeof import('./api/auth')>();
  return {
    ...actual,
    authApi: { currentUser: vi.fn(), login: vi.fn(), logout: vi.fn() },
  };
});

const user: AuthUser = { id: 7, username: 'demo-user-1', role: 'USER' };
let wrapper: VueWrapper;

function pending<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

async function ready() {
  wrapper = mount(App);
  await flushPromises();
}

async function credentials() {
  await wrapper.get('input[name="username"]').setValue('demo-user-1');
  await wrapper.get('input[name="password"]').setValue('synthetic-password');
}

beforeEach(() => {
  vi.mocked(authApi.currentUser).mockReset().mockResolvedValue(null);
  vi.mocked(authApi.login).mockReset().mockResolvedValue(user);
  vi.mocked(authApi.logout).mockReset().mockResolvedValue(undefined);
});
afterEach(() => wrapper?.unmount());

describe('authentication page', () => {
  it('checks the session before offering login or claiming authentication', () => {
    vi.mocked(authApi.currentUser).mockReturnValue(
      pending<AuthUser | null>().promise,
    );
    wrapper = mount(App);

    expect(wrapper.get('h1').text()).toBe('PulsePass');
    expect(wrapper.get('[role="status"]').text()).toContain('正在确认登录状态');
    expect(wrapper.find('form').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('欢迎回来');
  });

  it('offers labeled credentials without exposing the password', async () => {
    await ready();

    expect(wrapper.get('label[for="username"]').text()).toBe('账号');
    expect(wrapper.get('label[for="password"]').text()).toBe('密码');
    expect(wrapper.get('input[name="password"]').attributes()).toMatchObject({
      type: 'password',
      autocomplete: 'current-password',
    });
    expect(wrapper.get('button[type="submit"]').text()).toBe('登录');
  });

  it('restores only the server-provided account and role', async () => {
    vi.mocked(authApi.currentUser).mockResolvedValue({
      ...user,
      username: 'demo-admin',
      role: 'ADMIN',
    });
    await ready();

    expect(wrapper.text()).toContain('欢迎回来');
    expect(wrapper.text()).toContain('demo-admin');
    expect(wrapper.text()).toContain('管理员');
    expect(wrapper.find('form').exists()).toBe(false);
  });

  it('rejects empty credentials before calling the login endpoint', async () => {
    await ready();
    await wrapper.get('form').trigger('submit');

    expect(authApi.login).not.toHaveBeenCalled();
    expect(wrapper.get('[role="alert"]').text()).toContain('请输入账号和密码');
  });

  it('submits once while pending, clears the password, and waits for confirmed identity', async () => {
    const login = pending<AuthUser>();
    vi.mocked(authApi.login).mockReturnValue(login.promise);
    await ready();
    await credentials();
    await wrapper.get('form').trigger('submit');
    await wrapper.get('form').trigger('submit');

    expect(authApi.login).toHaveBeenCalledTimes(1);
    expect(authApi.login).toHaveBeenCalledWith(
      'demo-user-1',
      'synthetic-password',
      expect.any(AbortSignal),
    );
    expect(
      wrapper.get('button[type="submit"]').attributes('disabled'),
    ).toBeDefined();
    expect(
      (wrapper.get('input[name="password"]').element as HTMLInputElement).value,
    ).toBe('');
    expect(wrapper.text()).not.toContain('欢迎回来');
    login.resolve(user);
    await flushPromises();

    expect(wrapper.text()).toContain('demo-user-1');
    expect(wrapper.text()).toContain('普通用户');
    expect(wrapper.find('form').exists()).toBe(false);
  });

  it.each([
    [401, 'INVALID_CREDENTIALS', '账号或密码错误'],
    [403, 'CSRF_INVALID', '安全凭证已失效，请重试'],
    [409, 'CONFLICT', '操作发生冲突，请重试'],
    [503, 'AUTH_UNAVAILABLE', '认证服务暂不可用，请稍后重试'],
  ])(
    'shows a definitive HTTP %s rejection without claiming login',
    async (status, code, message) => {
      vi.mocked(authApi.login).mockRejectedValue(
        new AuthError(message as string, status as number, code as string),
      );
      await ready();
      await credentials();
      await wrapper.get('form').trigger('submit');
      await flushPromises();

      expect(wrapper.get('[role="alert"]').text()).toContain(message);
      expect(wrapper.find('form').exists()).toBe(true);
      expect(wrapper.text()).not.toContain('欢迎回来');
      expect(
        (wrapper.get('input[name="password"]').element as HTMLInputElement)
          .value,
      ).toBe('');
    },
  );

  it('recovers uncertain login through current-user lookup without resubmitting credentials', async () => {
    vi.mocked(authApi.login).mockRejectedValue(
      new AuthError('网络连接失败', 0, 'NETWORK_ERROR'),
    );
    await ready();
    await credentials();
    await wrapper.get('form').trigger('submit');
    await flushPromises();

    expect(wrapper.find('form').exists()).toBe(false);
    expect(wrapper.get('[role="alert"]').text()).toContain('尚未确认');
    expect(wrapper.text()).not.toContain('欢迎回来');
    vi.mocked(authApi.currentUser).mockResolvedValue(user);
    await wrapper.get('button').trigger('click');
    await flushPromises();

    expect(authApi.login).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).toContain('欢迎回来');
  });

  it('shows logout completion only after the server confirms it', async () => {
    vi.mocked(authApi.currentUser).mockResolvedValue(user);
    await ready();
    await wrapper.get('button').trigger('click');
    await flushPromises();

    expect(authApi.logout).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).toContain('已退出登录');
    expect(wrapper.find('form').exists()).toBe(true);
    expect(wrapper.text()).not.toContain('demo-user-1');
  });

  it('returns to login when logout reports an already expired session', async () => {
    vi.mocked(authApi.currentUser).mockResolvedValue(user);
    vi.mocked(authApi.logout).mockRejectedValue(
      new AuthError('会话已失效，请重新登录', 401, 'UNAUTHENTICATED'),
    );
    await ready();
    await wrapper.get('button').trigger('click');
    await flushPromises();

    expect(wrapper.text()).toContain('会话已失效');
    expect(wrapper.find('form').exists()).toBe(true);
    expect(wrapper.text()).not.toContain('已退出登录');
  });

  it('does not claim logout when its response was lost', async () => {
    vi.mocked(authApi.currentUser).mockResolvedValue(user);
    vi.mocked(authApi.logout).mockRejectedValue(
      new AuthError('网络连接失败', 0, 'NETWORK_ERROR'),
    );
    await ready();
    await wrapper.get('button').trigger('click');
    await flushPromises();

    expect(wrapper.get('[role="alert"]').text()).toContain('退出结果尚未确认');
    expect(wrapper.text()).not.toContain('已退出登录');
    expect(wrapper.find('form').exists()).toBe(false);
    expect(wrapper.get('button').text()).toBe('重新检查');
  });

  it('offers retry after session lookup fails instead of assuming the user is anonymous', async () => {
    vi.mocked(authApi.currentUser).mockRejectedValue(
      new AuthError('服务暂不可用', 503, 'HTTP_ERROR'),
    );
    await ready();

    expect(wrapper.find('form').exists()).toBe(false);
    expect(wrapper.get('[role="alert"]').text()).toContain('服务暂不可用');
    vi.mocked(authApi.currentUser).mockResolvedValue(null);
    await wrapper.get('button').trigger('click');
    await flushPromises();
    expect(wrapper.find('form').exists()).toBe(true);
  });

  it('aborts outstanding session work when the page unmounts', () => {
    vi.mocked(authApi.currentUser).mockReturnValue(
      pending<AuthUser | null>().promise,
    );
    wrapper = mount(App);
    const signal = vi.mocked(authApi.currentUser).mock.calls[0]?.[0];

    wrapper.unmount();

    expect(signal?.aborted).toBe(true);
  });
});
