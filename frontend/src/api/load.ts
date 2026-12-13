import { MonitoringError } from './monitoring';
export interface LoadSnapshot {
  status: 'RUNNING' | 'PASS' | 'FAIL';
  stage: string;
  mode: 'SMOKE' | 'FORMAL';
  vus: number;
  runId: string;
  elapsedSeconds: number;
  observedAt: string;
  counts: Record<string, number>;
  measured: Record<string, number | boolean | null> | null;
  failureCode: string | null;
}
export interface LoadState {
  available: boolean;
  reason: string | null;
  stale: boolean;
  snapshot: LoadSnapshot | null;
}

const object = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);
const number = (v: unknown): v is number =>
  typeof v === 'number' && Number.isFinite(v) && v >= 0;
function valid(v: unknown): v is LoadState {
  if (
    !object(v) ||
    typeof v.available !== 'boolean' ||
    typeof v.stale !== 'boolean'
  )
    return false;
  if (!v.available)
    return (
      v.snapshot === null &&
      ['NO_RUN', 'NOT_CONFIGURED', 'STATUS_UNAVAILABLE'].includes(
        String(v.reason),
      )
    );
  const s = v.snapshot;
  if (
    v.reason !== null ||
    !object(s) ||
    !['RUNNING', 'PASS', 'FAIL'].includes(String(s.status)) ||
    !['SMOKE', 'FORMAL'].includes(String(s.mode))
  )
    return false;
  if (
    ![
      'FINISHED',
      'MEASUREMENT_OR_VALIDATION',
      'WARMUP_OR_PREPARATION',
      'DATA_PREPARATION',
      'BUILD_OR_DATABASE_START',
    ].includes(String(s.stage))
  )
    return false;
  if (
    !number(s.vus) ||
    !Number.isInteger(s.vus) ||
    s.vus < 1 ||
    s.vus > 100 ||
    !number(s.elapsedSeconds)
  )
    return false;
  if (
    typeof s.runId !== 'string' ||
    !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(s.runId) ||
    typeof s.observedAt !== 'string' ||
    !Number.isFinite(Date.parse(s.observedAt))
  )
    return false;
  if (!object(s.counts)) return false;
  for (const k of [
    'NEW_ORDER',
    'REPLAY',
    'BUSINESS_REJECTION',
    'IN_PROGRESS',
    'SYSTEM_FAILURE',
  ]) {
    const n = s.counts[k];
    if (!number(n) || !Number.isSafeInteger(n)) return false;
  }
  if (s.measured !== null) {
    if (!object(s.measured)) return false;
    for (const [k, n] of Object.entries(s.measured)) {
      if (
        n !== null &&
        (['measurementComplete', 'effectiveTransactionLoad'].includes(k)
          ? typeof n !== 'boolean'
          : !number(n))
      )
        return false;
    }
  }
  return (
    s.failureCode === null ||
    ['MAVEN_FAILED', 'EVIDENCE_MISSING', 'LOAD_FAILED'].includes(
      String(s.failureCode),
    )
  );
}
export const loadApi = {
  async state(signal?: AbortSignal): Promise<LoadState> {
    const timeout = AbortSignal.timeout(10000);
    const combined = signal ? AbortSignal.any([signal, timeout]) : timeout;
    const response = await fetch('/api/admin/load-test', {
      method: 'GET',
      credentials: 'same-origin',
      cache: 'no-store',
      signal: combined,
    });
    if (!response.ok)
      throw new MonitoringError(
        response.status === 401
          ? '会话已失效'
          : response.status === 403
            ? '无压测查看权限'
            : '压测状态读取失败',
        response.status,
        'LOAD_STATUS_FAILED',
      );
    const data: unknown = await response.json();
    if (!valid(data))
      throw new MonitoringError(
        '压测状态格式不正确',
        response.status,
        'INVALID_LOAD_STATUS',
      );
    return data;
  },
};
