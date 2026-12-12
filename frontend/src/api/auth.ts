export interface AuthUser {
  id: number;
  username: string;
  role: 'USER' | 'ADMIN';
}

export class AuthError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: string,
  ) {
    super(message);
    this.name = 'AuthError';
  }
}

function object(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function invalidResponse(status: number): AuthError {
  return new AuthError(
    '服务器返回的数据无法确认，请重试',
    status,
    'INVALID_RESPONSE',
  );
}

async function request(
  path: string,
  init: RequestInit,
  signal?: AbortSignal,
): Promise<Response> {
  const timeout = AbortSignal.timeout(10000);
  try {
    return await fetch(path, {
      ...init,
      credentials: 'same-origin',
      cache: 'no-store',
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    });
  } catch (error) {
    if (signal?.aborted) throw error;
    throw new AuthError('网络连接失败，请重新检查登录状态', 0, 'NETWORK_ERROR');
  }
}

async function read(response: Response): Promise<unknown> {
  try {
    return await response.json();
  } catch {
    throw invalidResponse(response.status);
  }
}

async function checked(response: Response): Promise<unknown> {
  const data = await read(response);
  if (response.ok) return data;
  const code =
    object(data) &&
    typeof data.code === 'string' &&
    /^[A-Z][A-Z0-9_]{0,63}$/.test(data.code)
      ? data.code
      : 'HTTP_ERROR';
  const messages = new Map([
    ['INVALID_CREDENTIALS', '账号或密码错误'],
    ['UNAUTHENTICATED', '会话已失效，请重新登录'],
    ['CSRF_INVALID', '安全凭证已失效，请重试'],
    ['FORBIDDEN', '当前账号没有操作权限'],
    ['AUTH_UNAVAILABLE', '认证服务暂不可用，请稍后重试'],
  ]);
  const message =
    messages.get(code) ??
    (response.status === 409
      ? '操作发生冲突，请重试'
      : '服务暂不可用，请稍后重试');
  throw new AuthError(message, response.status, code);
}

function identity(value: unknown, status: number): AuthUser {
  if (
    !object(value) ||
    typeof value.id !== 'number' ||
    !Number.isSafeInteger(value.id) ||
    value.id <= 0 ||
    typeof value.username !== 'string' ||
    value.username.trim().length === 0 ||
    value.username.length > 100 ||
    (value.role !== 'USER' && value.role !== 'ADMIN')
  ) {
    throw invalidResponse(status);
  }
  return { id: value.id, username: value.username, role: value.role };
}

async function post(
  path: string,
  fields: URLSearchParams,
  signal?: AbortSignal,
): Promise<unknown> {
  const response = await request('/api/auth/csrf', { method: 'GET' }, signal);
  const csrf = await checked(response);
  if (
    !object(csrf) ||
    csrf.headerName !== 'X-CSRF-TOKEN' ||
    typeof csrf.token !== 'string' ||
    csrf.token.length === 0 ||
    csrf.token.length > 4096
  ) {
    throw invalidResponse(response.status);
  }
  return checked(
    await request(
      path,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/x-www-form-urlencoded',
          'X-CSRF-TOKEN': csrf.token,
        },
        body: fields,
      },
      signal,
    ),
  );
}

export const authApi = {
  async currentUser(signal?: AbortSignal): Promise<AuthUser | null> {
    const response = await request('/api/auth/me', { method: 'GET' }, signal);
    if (response.status === 401) return null;
    return identity(await checked(response), response.status);
  },
  async login(
    username: string,
    password: string,
    signal?: AbortSignal,
  ): Promise<AuthUser> {
    return identity(
      await post(
        '/api/auth/login',
        new URLSearchParams({ username, password }),
        signal,
      ),
      200,
    );
  },
  async logout(signal?: AbortSignal): Promise<void> {
    const result = await post(
      '/api/auth/logout',
      new URLSearchParams(),
      signal,
    );
    if (!object(result) || result.status !== 'LOGGED_OUT')
      throw invalidResponse(200);
  },
};
