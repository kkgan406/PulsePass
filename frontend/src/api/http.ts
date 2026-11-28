export class ApiError extends Error {
  constructor(public status: number | null, public code: string, public uncertain = false) { super(code) }
}
export function message(error: unknown): string {
  if (!(error instanceof ApiError)) return '操作未完成，请稍后重试。'
  if (error.status === 401) return '登录已失效，请重新登录。'
  if (error.status === 403) return '没有权限或安全验证已失效，请刷新页面后重试。'
  if (error.status === 409) return ({'Sold out':'票已售罄。','Active order already exists':'您已有该活动的有效订单。','ORDER_ALREADY_CANCELLED':'订单已取消，请刷新状态。','Idempotency key parameters differ':'请求参数与原购票意图不一致。'} as Record<string,string>)[error.code] ?? '当前状态发生冲突，请刷新后重试。'
  if (error.status === 400) return '请求信息不正确，请检查后重试。'
  if (error.status === 429) return '请求较多，请稍后重试。'
  return '网络或服务暂不可用，请稍后重试。'
}
type Csrf = { token: string; headerName: string }
async function csrf(): Promise<Csrf> { return request<Csrf>('/api/v1/auth/csrf') }
export async function request<T>(path: string, options: RequestInit = {}, timeoutMs = 15000): Promise<T> {
  const headers = new Headers(options.headers)
  const method = (options.method ?? 'GET').toUpperCase()
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) { const token = await csrf(); headers.set(token.headerName, token.token) }
  const controller = new AbortController(); const timer = window.setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await fetch(path, { ...options, headers, credentials: 'same-origin', signal: controller.signal })
    if (!response.ok) {
      let code = ''; try { const data = await response.json(); if (typeof data.error === 'string') code = data.error; else if (typeof data.errorCode === 'string') code = data.errorCode } catch { /* use status */ }
      throw new ApiError(response.status, code, response.status >= 500)
    }
    if (response.status === 204) return undefined as T
    return await response.json() as T
  } catch (e) { if (e instanceof ApiError) throw e; throw new ApiError(null, 'NETWORK_ERROR', true) }
  finally { window.clearTimeout(timer) }
}
export function jsonBody(data: unknown): RequestInit { return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) } }
