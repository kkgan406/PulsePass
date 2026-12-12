export const executionId = '11111111-1111-4111-8111-111111111111';
export const requestId = '22222222-2222-4222-8222-222222222222';
export const evidenceId = `E${'a'.repeat(32)}`;
export const observedAt = '2026-12-12T00:00:00Z';
export function agentAnswer() {
  return {
    executionId,
    status: 'COMPLETE',
    modelMode: 'MOCK',
    answerMode: 'VERIFIED_CLAIMS',
    answer: `数据库访问链路状态：UP（采集 ${observedAt}）[${evidenceId}]`,
    facts: [
      {
        evidenceId,
        field: '/database',
        value: 'UP',
        label: '数据库访问链路状态',
        unit: 'STATUS',
        observedAt,
        arguments: {},
        sourceFields: ['/database'],
      },
    ],
    evidence: [
      {
        executionId,
        evidenceId,
        callId: 'health',
        tool: 'get_system_health',
        arguments: {},
        status: 'SUCCESS',
        observedAt,
        recordedAt: observedAt,
        data: { status: 'UP', service: 'UP', database: 'UP', observedAt },
        errorCode: null,
      },
    ],
    limitations: ['MOCK：非在线模型推理。当前快照不能证明持续瓶颈。'],
  };
}
