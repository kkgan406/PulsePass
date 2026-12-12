import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { authApi, AuthError } from './auth';

const user = { id: 7, username: 'demo-user-1', role: 'USER' };
const fetchMock = vi.fn<typeof fetch>();
const reply = (value: unknown, status = 200) =>
  new Response(JSON.stringify(value), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
const csrf = (token = 'synthetic-token') =>
  reply({ headerName: 'X-CSRF-TOKEN', token });

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe('authentication transport', () => {
  it('treats current-user 401 as an anonymous session', async () => {
    fetchMock.mockResolvedValue(reply({ code: 'UNAUTHENTICATED' }, 401));

    await expect(authApi.currentUser()).resolves.toBeNull();
  });

  it('reads the server identity with same-origin credentials and without caching', async () => {
    fetchMock.mockResolvedValue(reply(user));

    await expect(authApi.currentUser()).resolves.toEqual(user);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/auth/me',
      expect.objectContaining({
        credentials: 'same-origin',
        cache: 'no-store',
      }),
    );
  });

  it.each([
    { ...user, role: 'SUPERUSER' },
    { ...user, id: 0 },
    { ...user, id: 1.5 },
    { ...user, username: '' },
    null,
  ])('rejects an unverifiable identity response: %j', async (identity) => {
    fetchMock.mockResolvedValue(reply(identity));

    await expect(authApi.currentUser()).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    });
  });

  it('fetches CSRF before sending credentials as a form without client identity claims', async () => {
    fetchMock.mockResolvedValueOnce(csrf()).mockResolvedValueOnce(reply(user));

    await expect(
      authApi.login('demo-user-1', 'synthetic-password'),
    ).resolves.toEqual(user);
    expect(fetchMock.mock.calls.map(([path]) => path)).toEqual([
      '/api/auth/csrf',
      '/api/auth/login',
    ]);
    const request = fetchMock.mock.calls[1]?.[1];
    expect(request).toMatchObject({
      method: 'POST',
      credentials: 'same-origin',
      headers: expect.objectContaining({ 'X-CSRF-TOKEN': 'synthetic-token' }),
    });
    expect(String(request?.body)).toBe(
      'username=demo-user-1&password=synthetic-password',
    );
  });

  it('obtains a fresh token for logout instead of reusing the pre-login token', async () => {
    fetchMock
      .mockResolvedValueOnce(csrf('before-login'))
      .mockResolvedValueOnce(reply(user))
      .mockResolvedValueOnce(csrf('after-login'))
      .mockResolvedValueOnce(reply({ status: 'LOGGED_OUT' }));

    await authApi.login('demo-user-1', 'synthetic-password');
    await authApi.logout();

    expect(fetchMock.mock.calls[3]?.[1]).toMatchObject({
      headers: expect.objectContaining({ 'X-CSRF-TOKEN': 'after-login' }),
    });
  });

  it.each([
    [401, 'INVALID_CREDENTIALS', '账号或密码错误'],
    [403, 'CSRF_INVALID', '安全凭证已失效，请重试'],
    [403, 'FORBIDDEN', '当前账号没有操作权限'],
    [409, 'CONFLICT', '操作发生冲突，请重试'],
    [503, 'AUTH_UNAVAILABLE', '认证服务暂不可用，请稍后重试'],
  ])(
    'preserves HTTP %s errors without showing arbitrary backend details',
    async (status, code, text) => {
      fetchMock
        .mockResolvedValueOnce(csrf())
        .mockResolvedValueOnce(
          reply(
            { code, message: 'synthetic-private-stack-detail' },
            status as number,
          ),
        );

      await expect(
        authApi.login('demo-user-1', 'synthetic-password'),
      ).rejects.toMatchObject({
        status,
        code,
        message: text,
      });
    },
  );

  it('never submits credentials when CSRF bootstrap fails', async () => {
    fetchMock.mockRejectedValue(
      new TypeError('synthetic-private-network-detail'),
    );

    await expect(
      authApi.login('demo-user-1', 'synthetic-password'),
    ).rejects.toMatchObject({
      code: 'NETWORK_ERROR',
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('rejects malformed CSRF data without posting credentials', async () => {
    fetchMock.mockResolvedValue(
      reply({ headerName: 'Unexpected-Header', token: 'synthetic-token' }),
    );

    await expect(
      authApi.login('demo-user-1', 'synthetic-password'),
    ).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('does not confirm logout from an invalid success body', async () => {
    fetchMock
      .mockResolvedValueOnce(csrf())
      .mockResolvedValueOnce(reply({ status: 'UNKNOWN' }));

    await expect(authApi.logout()).rejects.toBeInstanceOf(AuthError);
  });

  it('does not treat a server outage as an anonymous session', async () => {
    fetchMock.mockResolvedValue(reply({ code: 'SERVER_ERROR' }, 503));

    await expect(authApi.currentUser()).rejects.toMatchObject({ status: 503 });
  });
});
