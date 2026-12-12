<script setup lang="ts">
import { computed, onBeforeUnmount, shallowRef, ref } from 'vue';
import { agentApi, AgentError, type AgentAnswer } from '../api/agent';
const emit = defineEmits<{ expired: [] }>();
const question = ref(''),
  submitted = ref(''),
  error = ref(''),
  notice = ref('');
const busy = ref(false),
  blocked = ref(false);
const result = shallowRef<AgentAnswer | null>(null);
let active: AbortController | null = null;
let mounted = true;
const valid = computed(
  () => question.value.trim().length > 0 && question.value.length <= 2000,
);
const statuses = {
  COMPLETE: '已完成',
  INCOMPLETE: '结果不完整',
  FAILED: '执行失败',
};
const tools: Record<string, string> = {
  get_system_health: '系统健康',
  get_purchase_metrics: '购票指标',
  get_database_pool_metrics: '数据库连接池',
  get_order_statistics: '订单与库存统计',
  get_operational_diagnostics: '综合运行诊断',
};
const date = (value: string) =>
  new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    dateStyle: 'medium',
    timeStyle: 'medium',
  }).format(new Date(value));
function cancel() {
  active?.abort();
  active = null;
  busy.value = false;
  result.value = null;
  submitted.value = '';
  error.value = '';
  notice.value = '已停止等待，未采纳本次结果。';
}
async function ask() {
  if (busy.value || blocked.value || !mounted) return;
  result.value = null;
  submitted.value = '';
  error.value = '';
  notice.value = '';
  if (!valid.value) {
    error.value = '问题不能为空且不能超过 2000 字符';
    return;
  }
  const controller = new AbortController();
  active = controller;
  const currentQuestion = question.value;
  busy.value = true;
  try {
    const answer = await agentApi.ask(currentQuestion, controller.signal);
    if (!mounted || controller.signal.aborted || active !== controller) return;
    result.value = answer;
    submitted.value = currentQuestion;
  } catch (failure) {
    if (!mounted || controller.signal.aborted || active !== controller) return;
    error.value =
      failure instanceof AgentError
        ? `${failure.message}${failure.requestId ? `（请求 ${failure.requestId}）` : ''}`
        : '暂时无法取得回答，请稍后重试';
    if (failure instanceof AgentError && [401, 403].includes(failure.status)) {
      blocked.value = true;
      question.value = '';
      controller.abort();
      if (failure.status === 401) emit('expired');
    }
  } finally {
    if (mounted && active === controller) {
      active = null;
      busy.value = false;
    }
  }
}
onBeforeUnmount(() => {
  mounted = false;
  active?.abort();
  active = null;
  result.value = null;
  question.value = '';
  submitted.value = '';
});
</script>

<template>
  <section class="agent-panel" aria-label="Agent 工作台" :aria-busy="busy">
    <header>
      <p class="eyebrow">OPERATIONAL ASSISTANT</p>
      <h2>运营 Agent</h2>
      <p>查询业务与运行状态，结合本次证据判断。只读，不执行业务写入。</p>
    </header>
    <form aria-label="Agent 提问" @submit.prevent="ask">
      <label for="agent-question">运营问题</label>
      <textarea
        id="agent-question"
        v-model="question"
        maxlength="2000"
        rows="4"
        :disabled="busy || blocked"
        placeholder="例如：系统现在正常吗？"
      />
      <p class="hint">{{ question.length }} / 2000</p>
      <div class="actions">
        <button type="submit" :disabled="busy || blocked || !valid">
          提交问题</button
        ><button v-if="busy" type="button" class="secondary" @click="cancel">
          停止等待
        </button>
      </div>
    </form>
    <p v-if="busy" role="status">正在查询，请等待本次结果…</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert" class="failure">{{ error }}</p>
    <p v-if="blocked" class="hint">
      查询已停止，请通过账号区退出后重新确认身份。
    </p>
    <article v-if="result" class="agent-result">
      <p
        role="status"
        :class="result.status === 'COMPLETE' ? 'complete' : 'warning'"
      >
        {{ statuses[result.status] }}
      </p>
      <p>
        {{
          result.modelMode === 'MOCK'
            ? 'MOCK · 模拟模式，非在线模型'
            : 'REAL · 真实模型模式'
        }}
        ·
        {{
          result.answerMode === 'DETERMINISTIC' ? '确定性回退' : '事实已校验'
        }}
      </p>
      <p data-testid="agent-question">本次问题：{{ submitted }}</p>
      <div class="answer" aria-label="Agent 回答" tabindex="0">
        {{ result.answer }}
      </div>
      <ul aria-label="回答限制">
        <li v-for="(limitation, index) in result.limitations" :key="index">
          {{ limitation }}
        </li>
      </ul>
      <p class="identifiers">
        执行 {{ result.executionId }}<br />请求 {{ result.requestId }}
      </p>
      <details v-if="result.facts.length" class="facts">
        <summary>校验事实（{{ result.facts.length }}）</summary>
        <ul>
          <li
            v-for="fact in result.facts"
            :key="`${fact.evidenceId}:${fact.field}`"
          >
            {{ fact.label }}：{{
              fact.value === null ? '未知／无法计算' : fact.value
            }}
            · {{ fact.unit }}<br />来源 {{ fact.evidenceId }} ·
            {{ fact.sourceFields.join('、') }}
          </li>
        </ul>
      </details>
      <section data-testid="agent-evidence" aria-label="本次工具证据">
        <h3>本次工具证据（{{ result.evidence.length }}）</h3>
        <p v-if="!result.evidence.length">本次没有取得工具证据。</p>
        <details v-for="record in result.evidence" :key="record.evidenceId">
          <summary>
            {{ tools[record.tool] }} ·
            {{ record.status === 'SUCCESS' ? '成功采集' : '执行失败' }} ·
            {{ record.evidenceId }}
          </summary>
          <p>工具 {{ record.tool }} · 调用 {{ record.callId }}</p>
          <p>已校验参数 {{ JSON.stringify(record.arguments) }}</p>
          <p>
            记录时间（北京时间）
            <time :datetime="record.recordedAt">{{
              date(record.recordedAt)
            }}</time>
          </p>
          <p v-if="record.observedAt">
            观测时间（北京时间）
            <time :datetime="record.observedAt">{{
              date(record.observedAt)
            }}</time>
          </p>
          <p v-else>
            {{
              record.status === 'SUCCESS'
                ? '分项采集时间见结果，不代表同一时刻快照。'
                : '未取得有效观测。'
            }}
          </p>
          <p v-if="record.errorCode" class="failure">
            失败原因：{{ record.errorCode }}
          </p>
          <pre v-if="record.data !== null" tabindex="0">{{
            JSON.stringify(record.data, null, 2)
          }}</pre>
          <p v-else>未取得数据，不能当作零值。</p>
        </details>
      </section>
    </article>
  </section>
</template>

<style scoped>
.agent-panel {
  margin: 0 0 28px;
  padding: 26px;
  border: 1px solid #e1e4e9;
  border-radius: 18px;
  background: white;
  min-width: 0;
}
header h2 {
  margin: 8px 0;
}
header > p:last-child,
.hint,
.identifiers {
  color: #667085;
  font-size: 13px;
  line-height: 1.7;
}
form {
  margin-top: 22px;
}
label {
  display: block;
  margin-bottom: 9px;
  font-weight: 600;
}
textarea {
  width: 100%;
  resize: vertical;
  min-height: 110px;
  font: inherit;
  padding: 12px;
  border: 1px solid #cfd4de;
  border-radius: 9px;
  color: #182235;
  background: #fcfcfd;
}
textarea:focus-visible,
.answer:focus-visible,
pre:focus-visible,
summary:focus-visible {
  outline: 3px solid #9da8ef;
  outline-offset: 3px;
}
.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.actions button {
  width: auto;
}
.secondary {
  background: white;
  color: #303eaa;
}
.agent-result {
  margin-top: 24px;
  border-top: 1px solid #e1e4e9;
  padding-top: 14px;
  overflow-wrap: anywhere;
}
.answer {
  max-height: 32rem;
  overflow: auto;
  white-space: pre-wrap;
  padding: 16px;
  background: #f6f7fb;
  border-radius: 10px;
  line-height: 1.8;
}
.complete {
  color: #286447;
  font-weight: 600;
}
.warning {
  color: #915b0a;
  font-weight: 600;
}
.failure {
  color: #a33026;
}
ul {
  padding-left: 22px;
  line-height: 1.8;
}
details {
  margin: 14px 0;
  padding: 14px;
  border: 1px solid #e1e4e9;
  border-radius: 10px;
}
summary {
  cursor: pointer;
  overflow-wrap: anywhere;
  line-height: 1.7;
}
pre {
  max-height: 24rem;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 12px;
  line-height: 1.7;
}
@media (max-width: 600px) {
  .agent-panel {
    padding: 18px;
  }
  .actions button {
    width: 100%;
  }
}
</style>
