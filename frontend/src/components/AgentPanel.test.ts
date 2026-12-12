import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { agentApi, AgentError, type AgentAnswer } from '../api/agent';
import {
  agentAnswer,
  requestId,
  executionId,
  evidenceId,
  observedAt,
} from '../test/agent-fixtures';
import AgentPanel from './AgentPanel.vue';
vi.mock('../api/agent', async (original) => ({
  ...(await original<typeof import('../api/agent')>()),
  agentApi: { ask: vi.fn() },
}));
let wrapper: VueWrapper;
const reply = () => ({ ...agentAnswer(), requestId }) as AgentAnswer;
const button = (name: string) =>
  wrapper.findAll('button').find((item) => item.text() === name)!;
async function submit(question = '系统正常吗？') {
  await wrapper.get('textarea').setValue(question);
  await wrapper.get('form[aria-label="Agent 提问"]').trigger('submit');
}
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(agentApi.ask).mockResolvedValue(reply());
  wrapper = mount(AgentPanel);
});
afterEach(() => wrapper?.unmount());

it('does not query automatically or submit empty and oversized questions', async () => {
  expect(agentApi.ask).not.toHaveBeenCalled();
  expect(wrapper.get('textarea').attributes('maxlength')).toBe('2000');
  await submit('  ');
  await submit('x'.repeat(2001));
  expect(agentApi.ask).not.toHaveBeenCalled();
  expect(wrapper.text()).toContain('2000');
});
it('shows loading and prevents duplicate submissions while preserving the original question', async () => {
  vi.mocked(agentApi.ask).mockReturnValue(new Promise(() => {}));
  await submit(' 原问题 ');
  await wrapper.get('form').trigger('submit');
  expect(agentApi.ask).toHaveBeenCalledTimes(1);
  expect(agentApi.ask).toHaveBeenCalledWith(
    ' 原问题 ',
    expect.any(AbortSignal),
  );
  expect(wrapper.text()).toContain('正在查询');
  expect(button('提交问题').attributes('disabled')).toBeDefined();
});
it('shows complete status, explicit mode, answer, limitations and expandable evidence', async () => {
  await submit();
  await flushPromises();
  expect(wrapper.text()).toContain('已完成');
  expect(wrapper.text()).toContain('MOCK');
  expect(wrapper.text()).toContain('非在线模型');
  expect(wrapper.text()).toContain('事实已校验');
  expect(wrapper.text()).toContain(reply().answer);
  expect(wrapper.text()).toContain(executionId);
  expect(wrapper.text()).toContain(requestId);
  const evidence = wrapper.get('[data-testid="agent-evidence"]');
  expect(evidence.findAll('details')).toHaveLength(1);
  expect(evidence.get('summary').text()).toContain(evidenceId);
  expect(evidence.text()).toContain('系统健康');
  expect(evidence.text()).toContain('health');
  expect(
    evidence
      .findAll('time')
      .some((time) => time.attributes('datetime') === observedAt),
  ).toBe(true);
  expect(evidence.text()).toContain('北京时间');
  expect(evidence.get('pre').text()).toContain('UP');
});
it.each(['INCOMPLETE', 'FAILED'] as const)(
  'does not mislabel structured %s as success',
  async (status) => {
    const data = reply();
    data.status = status;
    data.answerMode = 'DETERMINISTIC';
    data.limitations = ['工具超时，仅保留已有证据'];
    if (status === 'FAILED') {
      data.facts = [];
      data.answer = '无法判断';
      data.evidence[0] = {
        ...data.evidence[0]!,
        status: 'FAILED',
        data: null,
        observedAt: null,
        errorCode: 'TOOL_TIMEOUT',
      };
    }
    vi.mocked(agentApi.ask).mockResolvedValue(data);
    await submit();
    await flushPromises();
    expect(wrapper.text()).toContain(
      status === 'INCOMPLETE' ? '结果不完整' : '执行失败',
    );
    expect(wrapper.text()).not.toContain('已完成');
    expect(wrapper.text()).toContain('确定性回退');
    expect(wrapper.text()).toContain('工具超时，仅保留已有证据');
    if (status === 'FAILED') {
      expect(wrapper.text()).toContain('未取得数据');
      expect(wrapper.text()).not.toContain('数据库访问链路状态：UP');
    }
  },
);
it('clears previous answers as soon as a new query starts and keeps them absent on network errors', async () => {
  await submit();
  await flushPromises();
  expect(wrapper.text()).toContain(evidenceId);
  let reject!: (error: unknown) => void;
  vi.mocked(agentApi.ask).mockReturnValue(
    new Promise((_resolve, fail) => {
      reject = fail;
    }),
  );
  await submit('新问题');
  expect(wrapper.text()).not.toContain(evidenceId);
  reject(new AgentError('网络连接失败，未取得本次结果', 0, 'NETWORK_ERROR'));
  await flushPromises();
  expect(wrapper.get('[role="alert"]').text()).toContain('网络连接失败');
  expect(wrapper.text()).not.toContain(evidenceId);
});
it('cancels explicitly and ignores a late result even after another query starts', async () => {
  let resolve!: (value: AgentAnswer) => void;
  vi.mocked(agentApi.ask).mockReturnValueOnce(
    new Promise((done) => {
      resolve = done;
    }),
  );
  await submit('旧问题');
  const signal = vi.mocked(agentApi.ask).mock.calls[0]![1]!;
  await button('停止等待').trigger('click');
  expect(signal.aborted).toBe(true);
  expect(wrapper.text()).toContain('已停止等待');
  const next = reply();
  next.answer = '新查询结果';
  vi.mocked(agentApi.ask).mockResolvedValue(next);
  await submit('新问题');
  await flushPromises();
  resolve(reply());
  await flushPromises();
  expect(wrapper.get('[aria-label="Agent 回答"]').text()).toBe('新查询结果');
  expect(wrapper.get('[aria-label="Agent 回答"]').text()).not.toContain(
    '数据库访问链路状态：UP',
  );
});
it('aborts on unmount and never emits expiry from a late request', async () => {
  let reject!: (error: unknown) => void;
  vi.mocked(agentApi.ask).mockReturnValue(
    new Promise((_resolve, fail) => {
      reject = fail;
    }),
  );
  await submit();
  const signal = vi.mocked(agentApi.ask).mock.calls[0]![1]!;
  wrapper.unmount();
  expect(signal.aborted).toBe(true);
  reject(new AgentError('会话失效', 401, 'UNAUTHENTICATED'));
  await flushPromises();
  expect(wrapper.emitted('expired')).toBeUndefined();
});
it.each([401, 403])(
  'clears private state and stops future queries after HTTP %s',
  async (status) => {
    await submit();
    await flushPromises();
    vi.mocked(agentApi.ask).mockRejectedValue(
      new AgentError(
        '无权继续查询',
        status,
        status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN',
        requestId,
      ),
    );
    await submit('新问题');
    await flushPromises();
    expect(wrapper.text()).not.toContain(evidenceId);
    expect(wrapper.get('textarea').element.value).toBe('');
    expect(wrapper.emitted('expired')?.length ?? 0).toBe(
      status === 401 ? 1 : 0,
    );
    await wrapper.get('form').trigger('submit');
    expect(agentApi.ask).toHaveBeenCalledTimes(2);
    expect(wrapper.get('[role="alert"]').text()).toContain(requestId);
  },
);
it('keeps the submitted question attached to the answer when the draft is edited', async () => {
  await submit('已提交问题');
  await flushPromises();
  await wrapper.get('textarea').setValue('未提交草稿');
  expect(wrapper.get('[data-testid="agent-question"]').text()).toContain(
    '已提交问题',
  );
  expect(wrapper.get('[data-testid="agent-question"]').text()).not.toContain(
    '未提交草稿',
  );
});
it('escapes response markup and does not echo arbitrary exception messages', async () => {
  const data = reply();
  data.answer = '<img src=x onerror=alert(1)>';
  vi.mocked(agentApi.ask).mockResolvedValue(data);
  await submit();
  await flushPromises();
  expect(wrapper.text()).toContain('<img');
  expect(wrapper.find('img').exists()).toBe(false);
  vi.mocked(agentApi.ask).mockRejectedValue(new Error('secret-value'));
  await submit('下一问');
  await flushPromises();
  expect(wrapper.get('[role="alert"]').text()).not.toContain('secret-value');
});
