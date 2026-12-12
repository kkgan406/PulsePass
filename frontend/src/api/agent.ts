import { validAnswer, uuid } from './agent-validation';

export class AgentError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: string,
    readonly requestId = '',
  ) {
    super(message);
  }
}
export interface AgentEvidence {
  executionId: string;
  evidenceId: string;
  callId: string;
  tool: string;
  arguments: Record<string, number>;
  status: 'SUCCESS' | 'FAILED';
  observedAt: string | null;
  recordedAt: string;
  data: Record<string, unknown> | null;
  errorCode: string | null;
}
export interface AgentFact {
  evidenceId: string;
  field: string;
  value: string | number | boolean | null;
  label: string;
  unit: string;
  observedAt: string;
  arguments: Record<string, number>;
  sourceFields: string[];
}
export interface AgentAnswer {
  executionId: string;
  requestId: string;
  status: 'COMPLETE' | 'INCOMPLETE' | 'FAILED';
  modelMode: 'MOCK' | 'REAL';
  answerMode: 'VERIFIED_CLAIMS' | 'DETERMINISTIC';
  answer: string;
  facts: AgentFact[];
  evidence: AgentEvidence[];
  limitations: string[];
}
export const agentApi = {
  async ask(question: string, signal?: AbortSignal): Promise<AgentAnswer> {
    if (
      typeof question !== 'string' ||
      !question.trim() ||
      question.length > 2000
    )
      throw new AgentError(
        '问题不能为空且不能超过 2000 字符',
        400,
        'INVALID_AGENT_QUESTION',
      );
    const body = JSON.stringify({ question });
    if (new TextEncoder().encode(body).length > 8192)
      throw new AgentError(
        '问题编码后的请求过大，请缩短问题',
        413,
        'AGENT_REQUEST_TOO_LARGE',
      );
    signal?.throwIfAborted();
    const timeout = AbortSignal.timeout(75000);
    const combined = signal ? AbortSignal.any([signal, timeout]) : timeout;
    const request = async (path: string, init: RequestInit) => {
      try {
        combined.throwIfAborted();
        const response = await fetch(path, {
          ...init,
          credentials: 'same-origin',
          cache: 'no-store',
          signal: combined,
        });
        let data: unknown;
        try {
          data = await response.json();
        } catch {
          if (response.ok) invalid(response.status);
        }
        combined.throwIfAborted();
        const headerId = response.headers.get('X-Request-Id');
        const id = uuid(headerId) ? headerId : '';
        if (!response.ok) {
          const raw =
            typeof data === 'object' && data !== null
              ? (data as Record<string, unknown>)
              : {};
          const code =
            typeof raw.code === 'string' && Object.hasOwn(messages, raw.code)
              ? raw.code
              : response.status === 401
                ? 'UNAUTHENTICATED'
                : response.status === 403
                  ? 'FORBIDDEN'
                  : 'HTTP_ERROR';
          throw new AgentError(
            messages[code] ?? 'Agent 服务暂不可用，请稍后重试',
            response.status,
            code,
            uuid(raw.requestId) && raw.requestId === id ? id : '',
          );
        }
        return { data, requestId: id };
      } catch (error) {
        if (signal?.aborted) {
          signal.throwIfAborted();
        }
        if (timeout.aborted)
          throw new AgentError(
            '等待超时，未确认本次结果，可重新发起查询',
            0,
            'REQUEST_TIMEOUT',
          );
        if (error instanceof AgentError) throw error;
        throw new AgentError(
          '网络连接失败，未取得本次结果',
          0,
          'NETWORK_ERROR',
        );
      }
    };
    const csrf = (await request('/api/auth/csrf', { method: 'GET' })).data;
    if (
      typeof csrf !== 'object' ||
      csrf === null ||
      !('headerName' in csrf) ||
      csrf.headerName !== 'X-CSRF-TOKEN' ||
      !('token' in csrf) ||
      typeof csrf.token !== 'string' ||
      !/^[!-~]{1,4096}$/.test(csrf.token)
    )
      invalid();
    combined.throwIfAborted();
    const response = await request('/api/admin/agent/chat', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-CSRF-TOKEN': csrf.token,
      },
      body,
    });
    if (!response.requestId || !validAnswer(response.data)) invalid(200);
    return { ...response.data, requestId: response.requestId };
  },
};

function invalid(status = 0): never {
  throw new AgentError(
    '返回的数据无法确认，请重新发起查询',
    status,
    'INVALID_RESPONSE',
  );
}
const messages: Record<string, string> = {
  UNAUTHENTICATED: '会话已失效，请重新登录',
  FORBIDDEN: '当前账号没有 Agent 权限',
  CSRF_INVALID: '安全凭证已失效，请重新查询',
  INVALID_AGENT_QUESTION: '问题格式不合法，请检查后重试',
  AGENT_REQUEST_TOO_LARGE: '问题编码后的请求过大，请缩短问题',
  UNSUPPORTED_MEDIA_TYPE: '请求格式不受支持',
  AGENT_UNAVAILABLE: 'Agent 依赖暂不可用，请稍后重试',
  AUTH_UNAVAILABLE: '认证服务暂不可用',
  INTERNAL_ERROR: 'Agent 请求未能完成',
};
