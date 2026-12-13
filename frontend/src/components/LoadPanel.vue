<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { loadApi, type LoadState } from '../api/load';
import { MonitoringError } from '../api/monitoring';
const emit = defineEmits<{ expired: [] }>();
const state = ref<LoadState | null>(null),
  error = ref(''),
  busy = ref(false),
  blocked = ref(false);
const lifetime = new AbortController();
let timer: ReturnType<typeof setTimeout> | undefined;
const history = ref<number[]>([]);
let run = '',
  observed = '';
const snapshot = computed(() => state.value?.snapshot);
const names: Record<string, string> = {
  NEW_ORDER: '新成交',
  REPLAY: '幂等重放',
  BUSINESS_REJECTION: '业务拒绝',
  IN_PROGRESS: '处理中',
  SYSTEM_FAILURE: '系统失败',
};
const stages: Record<string, string> = {
  BUILD_OR_DATABASE_START: '构建／数据库启动',
  DATA_PREPARATION: '准备账号和票种',
  WARMUP_OR_PREPARATION: '准备／预热',
  MEASUREMENT_OR_VALIDATION: '测量／持久化核验',
  FINISHED: '运行结束',
};
const statusNames = { RUNNING: '正在运行', PASS: '测试通过', FAIL: '测试失败' };
const failures: Record<string, string> = {
  MAVEN_FAILED: '构建或测试执行失败',
  EVIDENCE_MISSING: '最终证据缺失',
  LOAD_FAILED: '压测或持久化核验失败',
};
const absent: Record<string, string> = {
  NO_RUN: '尚未运行压测，请先运行本地压测脚本。',
  NOT_CONFIGURED: '后端尚未配置压测状态源，请通过本地启动脚本重启后端。',
  STATUS_UNAVAILABLE: '压测状态暂不可用，等待下一次观测。',
};
const measures = [
  ['uniqueNewOrders', '正式新成交', ''],
  ['totalRps', '总 RPS', ''],
  ['newOrdersPerSecond', '新订单/s', ''],
  ['p50Millis', 'P50', ' ms'],
  ['p95Millis', 'P95', ' ms'],
  ['p99Millis', 'P99', ' ms'],
] as const;
const points = computed(() =>
  history.value
    .map(
      (n, i) =>
        `${(i * 600) / Math.max(1, history.value.length - 1)},${130 - (n * 110) / Math.max(1, ...history.value)}`,
    )
    .join(' '),
);
const date = (value: string) =>
  new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    dateStyle: 'short',
    timeStyle: 'medium',
  }).format(new Date(value));
async function refresh() {
  if (busy.value || blocked.value || lifetime.signal.aborted) return;
  if (timer) clearTimeout(timer);
  busy.value = true;
  error.value = '';
  try {
    const value = await loadApi.state(lifetime.signal);
    if (lifetime.signal.aborted) return;
    state.value = value;
    const s = value.snapshot;
    if (!s || s.runId !== run) {
      history.value = [];
      run = s?.runId ?? '';
      observed = '';
    }
    if (s && !value.stale && s.observedAt !== observed) {
      history.value.push(s.counts.NEW_ORDER!);
      if (history.value.length > 120) history.value.shift();
      observed = s.observedAt;
    }
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    if (
      failure instanceof MonitoringError &&
      [401, 403].includes(failure.status)
    ) {
      state.value = null;
      history.value = [];
      blocked.value = true;
      error.value =
        failure.status === 401
          ? '会话已失效，请重新登录。'
          : '当前账号无压测查看权限。';
      if (failure.status === 401) emit('expired');
    } else error.value = '压测状态读取失败；已有数值仅为先前观测。';
  } finally {
    busy.value = false;
    if (!lifetime.signal.aborted && !blocked.value)
      timer = setTimeout(() => void refresh(), 2000);
  }
}
onMounted(() => void refresh());
onBeforeUnmount(() => {
  lifetime.abort();
  if (timer) clearTimeout(timer);
});
</script>

<template>
  <section class="card load-panel" aria-label="隔离压测">
    <header class="load-heading">
      <h3>隔离压测</h3>
      <button :disabled="busy || blocked" @click="refresh">刷新压测</button>
    </header>
    <p class="muted">
      独立测试库 · 每 2
      秒自动观察；压测运行在独立实例，不计入本页当前业务指标。启动入口：scripts/run-load-dashboard.ps1。
    </p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="!state && !error" role="status">正在读取压测状态…</p>
    <p v-if="state && !state.available" role="status">
      {{ absent[state.reason ?? ''] }}
    </p>
    <template v-if="snapshot">
      <p>
        <strong :class="snapshot.status.toLowerCase()">{{
          statusNames[snapshot.status]
        }}</strong>
        · {{ stages[snapshot.stage] }} · {{ snapshot.mode }} ·
        {{ snapshot.vus }} VUs
      </p>
      <p v-if="state?.stale" role="alert">
        状态已停止更新；下列数值为最后观测，不代表仍在运行。
      </p>
      <p v-if="snapshot.failureCode" role="alert">
        {{ failures[snapshot.failureCode] }}
      </p>
      <dl class="load-metrics">
        <div v-for="(name, key) in names" :key="key">
          <dt>{{ name }}</dt>
          <dd
            :data-testid="key === 'NEW_ORDER' ? 'load-new-orders' : undefined"
          >
            {{ snapshot.counts[key] }}
          </dd>
        </div>
      </dl>
      <p class="muted">
        累计新成交趋势（含预热，最近
        {{ history.length }} 次观测）；刷新页面后重新采样。纵轴 0—{{
          Math.max(1, ...history)
        }}
        笔。
      </p>
      <svg viewBox="0 0 600 140" role="img" aria-label="压测累计新成交趋势">
        <polyline
          :points="points"
          fill="none"
          stroke="currentColor"
          stroke-width="3"
        />
      </svg>
      <h4>正式测量结果</h4>
      <p class="muted">
        仅使用 MEASURED 阶段归档；准备与预热计数不作为正式
        RPS。最终通过还需完成持久化核验。
      </p>
      <dl class="load-metrics">
        <div v-for="[key, label, unit] in measures" :key="key">
          <dt>{{ label }}</dt>
          <dd
            :data-testid="
              key === 'p95Millis'
                ? 'load-p95'
                : key === 'totalRps'
                  ? 'load-rps'
                  : undefined
            "
          >
            {{
              snapshot.measured?.[key] == null
                ? '尚未取得'
                : String(snapshot.measured[key]) + unit
            }}
          </dd>
        </div>
      </dl>
      <p v-if="snapshot.measured" class="muted">
        完整测量：{{
          snapshot.measured.measurementComplete == null
            ? '未知'
            : snapshot.measured.measurementComplete
              ? '是'
              : '否'
        }}
        · 有效交易负载：{{
          snapshot.measured.effectiveTransactionLoad == null
            ? '未知'
            : snapshot.measured.effectiveTransactionLoad
              ? '是'
              : '否'
        }}
      </p>
      <p class="muted load-meta">
        运行 {{ snapshot.runId }} · 观测
        <time :datetime="snapshot.observedAt">{{
          date(snapshot.observedAt)
        }}</time
        >（北京时间）· 看板在线 {{ snapshot.elapsedSeconds }} 秒
      </p>
    </template>
  </section>
</template>

<style scoped>
.load-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
}
.load-heading button {
  width: auto;
  flex: none;
}
.load-heading h3 {
  margin: 0;
}
.load-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(110px, 1fr));
  gap: 1rem;
}
.load-metrics dd {
  margin: 0.5rem 0;
  font-size: 1.4rem;
  font-variant-numeric: tabular-nums;
}
.load-meta {
  overflow-wrap: anywhere;
}
svg {
  width: 100%;
  height: 160px;
  color: #7575f3;
  border-bottom: 1px solid #aaa;
}
.pass {
  color: #168153;
}
.fail {
  color: #b33647;
}
</style>
