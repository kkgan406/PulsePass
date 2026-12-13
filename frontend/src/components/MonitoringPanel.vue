<script setup lang="ts">
import LoadPanel from './LoadPanel.vue';
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import {
  monitoringApi,
  MonitoringError,
  type Diagnostics,
  type Statistics,
  type StatisticsFilter,
} from '../api/monitoring';
const emit = defineEmits<{ expired: [] }>();
const diagnostic = ref<Diagnostics | null>(null);
const statistics = ref<Statistics | null>(null);
const diagnosticBusy = ref(false),
  statisticsBusy = ref(false);
const diagnosticError = ref(''),
  statisticsError = ref('');
const forbidden = ref(false),
  expired = ref(false);
const eventId = ref(''),
  ticketTypeId = ref('');
const activeFilter = ref<StatisticsFilter>({});
const lifetime = new AbortController();
const blocked = computed(() => forbidden.value || expired.value);
const busy = computed(() => diagnosticBusy.value || statisticsBusy.value);
const states: Record<string, string> = {
  UP: '正常',
  DOWN: '不可用',
  UNKNOWN: '未知',
};
const poolReasons: Record<string, string> = {
  POOL_CLOSED: '连接池已关闭',
  POOL_NOT_STARTED: '连接池尚未启动',
  POOL_NOT_SUPPORTED: '连接池类型暂不支持',
  POOL_METRICS_UNAVAILABLE: '连接池数据暂不可用',
};
const reasons: Record<string, string> = {
  OUT_OF_STOCK: '售罄',
  LIMIT_REACHED: '有效订单限购',
  EVENT_NOT_ON_SALE: '活动不可售',
  TICKET_TYPE_NOT_FOUND: '票种不存在',
  IDEMPOTENCY_CONFLICT: '幂等参数冲突',
  INVALID_REQUEST: '参数不合法',
  OTHER: '其他业务拒绝',
};
const eventStates: Record<string, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  CLOSED: '已关闭',
};
const date = (value: string) =>
  new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    dateStyle: 'medium',
    timeStyle: 'medium',
  }).format(new Date(value));
function errorMessage(failure: unknown) {
  return failure instanceof MonitoringError
    ? `${failure.message}${failure.requestId ? `（请求 ${failure.requestId}）` : ''}`
    : '监控数据暂不可用，请稍后重试';
}
function denied(failure: unknown) {
  if (
    !(failure instanceof MonitoringError) ||
    ![401, 403].includes(failure.status)
  )
    return;
  diagnostic.value = null;
  statistics.value = null;
  if (failure.status === 401 && !expired.value) {
    expired.value = true;
    emit('expired');
  } else if (failure.status === 403) forbidden.value = true;
  lifetime.abort();
}
async function loadDiagnostic() {
  if (diagnosticBusy.value || blocked.value || lifetime.signal.aborted) return;
  diagnosticBusy.value = true;
  diagnostic.value = null;
  diagnosticError.value = '';
  try {
    const result = await monitoringApi.diagnostics(lifetime.signal);
    if (!lifetime.signal.aborted) diagnostic.value = result;
  } catch (failure) {
    if (!lifetime.signal.aborted) {
      diagnosticError.value = errorMessage(failure);
      denied(failure);
    }
  } finally {
    if (!lifetime.signal.aborted) diagnosticBusy.value = false;
  }
}
async function loadStatistics(page = 0) {
  if (statisticsBusy.value || blocked.value || lifetime.signal.aborted) return;
  statisticsBusy.value = true;
  statistics.value = null;
  statisticsError.value = '';
  try {
    const result = await monitoringApi.statistics(
      { ...activeFilter.value, page, size: 20 },
      lifetime.signal,
    );
    if (!lifetime.signal.aborted) statistics.value = result;
  } catch (failure) {
    if (!lifetime.signal.aborted) {
      statisticsError.value = errorMessage(failure);
      denied(failure);
    }
  } finally {
    if (!lifetime.signal.aborted) statisticsBusy.value = false;
  }
}
function id(value: string): number | undefined {
  if (!value) return undefined;
  if (
    !/^[0-9]+$/.test(value) ||
    !Number.isSafeInteger(Number(value)) ||
    Number(value) <= 0
  )
    throw new Error('INVALID_FILTER');
  return Number(value);
}
function apply() {
  if (statisticsBusy.value || blocked.value) return;
  try {
    const event = id(eventId.value),
      ticket = id(ticketTypeId.value);
    activeFilter.value = {
      ...(event === undefined ? {} : { eventId: event }),
      ...(ticket === undefined ? {} : { ticketTypeId: ticket }),
    };
  } catch {
    statistics.value = null;
    statisticsError.value = '请输入合法的活动或票种 ID';
    return;
  }
  void loadStatistics(0);
}
function clear() {
  eventId.value = '';
  ticketTypeId.value = '';
  apply();
}
function refresh() {
  if (busy.value || blocked.value) return;
  void loadDiagnostic();
  apply();
}
const newRate = computed(() => {
  const p = diagnostic.value?.purchase;
  if (!p) return '';
  const seconds = (Date.parse(p.observedAt) - Date.parse(p.startedAt)) / 1000;
  return seconds > 0 ? (p.newOrders / seconds).toFixed(2) : '暂无有效统计时长';
});
const nextDisabled = computed(
  () =>
    !statistics.value ||
    statisticsBusy.value ||
    (statistics.value.page + 1) * statistics.value.size >=
      statistics.value.totalElements,
);
onMounted(refresh);
onBeforeUnmount(() => lifetime.abort());
</script>

<template>
  <section class="monitor" aria-label="运行监控">
    <header class="heading">
      <div>
        <p class="eyebrow">OPERATIONS</p>
        <h2>运行监控</h2>
      </div>
      <button :disabled="busy || blocked" @click="refresh">刷新监控</button>
    </header>
    <p class="muted">
      只读监控 · 时间均为北京时间；各部分独立采样，快照不代表持续趋势。
    </p>
    <p v-if="expired" role="alert">会话已失效，请重新登录。</p>
    <p v-else-if="forbidden" role="alert">
      当前账号无监控权限，请退出后重新确认身份。
    </p>
    <template v-else>
      <LoadPanel @expired="emit('expired')" />
      <section
        class="card"
        aria-label="服务与连接池"
        :aria-busy="diagnosticBusy"
      >
        <h3>服务与连接池</h3>
        <p v-if="diagnosticBusy" role="status">正在读取运行数据…</p>
        <p v-if="diagnosticError" role="alert">{{ diagnosticError }}</p>
        <template v-if="diagnostic">
          <p>
            整体状态：<strong>{{ states[diagnostic.health.status] }}</strong> ·
            服务存活：{{ states[diagnostic.health.service] }}
          </p>
          <p>数据库访问：{{ states[diagnostic.health.database] }}</p>
          <p class="muted">
            健康采集时间：<time :datetime="diagnostic.health.observedAt">{{
              date(diagnostic.health.observedAt)
            }}</time>
          </p>
          <dl v-if="diagnostic.pool.available" class="metrics">
            <div>
              <dt>活跃连接</dt>
              <dd data-testid="pool-active">{{ diagnostic.pool.active }}</dd>
            </div>
            <div>
              <dt>空闲连接</dt>
              <dd>{{ diagnostic.pool.idle }}</dd>
            </div>
            <div>
              <dt>最大连接</dt>
              <dd data-testid="pool-max">{{ diagnostic.pool.max }}</dd>
            </div>
            <div>
              <dt>等待连接</dt>
              <dd>{{ diagnostic.pool.waiting }}</dd>
            </div>
          </dl>
          <p v-else role="status">
            {{
              poolReasons[diagnostic.pool.unavailableReason ?? ''] ??
              '连接池数据不可用'
            }}；读数未知。
          </p>
          <p class="muted">
            连接池采集时间：<time :datetime="diagnostic.pool.observedAt">{{
              date(diagnostic.pool.observedAt)
            }}</time>
            · 单位：连接数
          </p>
        </template>
      </section>
      <section v-if="diagnostic" class="card" aria-label="购票运行指标">
        <h3>购票运行指标</h3>
        <p class="muted">
          采集器启动：<time :datetime="diagnostic.purchase.startedAt">{{
            date(diagnostic.purchase.startedAt)
          }}</time
          >；应用重建后累计计数清零。
        </p>
        <dl class="metrics">
          <div>
            <dt>购票请求</dt>
            <dd data-testid="metric-requests">
              {{ diagnostic.purchase.requests }}
            </dd>
          </div>
          <div>
            <dt>新订单成功</dt>
            <dd data-testid="metric-new-orders">
              {{ diagnostic.purchase.newOrders }}
            </dd>
          </div>
          <div>
            <dt>幂等重放</dt>
            <dd data-testid="metric-replays">
              {{ diagnostic.purchase.replays }}
            </dd>
          </div>
          <div>
            <dt>业务拒绝</dt>
            <dd>{{ diagnostic.purchase.businessRejections }}</dd>
          </div>
          <div>
            <dt>处理中响应</dt>
            <dd>{{ diagnostic.purchase.inProgressResponses }}</dd>
          </div>
          <div>
            <dt>系统失败</dt>
            <dd>{{ diagnostic.purchase.systemFailures }}</dd>
          </div>
          <div>
            <dt>在途请求</dt>
            <dd>{{ diagnostic.purchase.inFlight }}</dd>
          </div>
          <div>
            <dt>完成成功率</dt>
            <dd data-testid="metric-success-rate">
              {{
                diagnostic.purchase.successRate === null
                  ? '暂无可计算成功率'
                  : `${(diagnostic.purchase.successRate * 100).toFixed(2)}%`
              }}
            </dd>
          </div>
          <div>
            <dt>平均新订单/秒</dt>
            <dd data-testid="metric-new-rate">{{ newRate }}</dd>
          </div>
          <div>
            <dt>平均处理延迟</dt>
            <dd data-testid="metric-mean-latency">
              {{
                diagnostic.purchase.latencyCount
                  ? `${(diagnostic.purchase.totalLatencyMillis / diagnostic.purchase.latencyCount).toFixed(2)} ms`
                  : '尚无延迟样本'
              }}
            </dd>
          </div>
          <div>
            <dt>最大处理延迟</dt>
            <dd>
              {{
                diagnostic.purchase.latencyCount
                  ? `${diagnostic.purchase.maxLatencyMillis.toFixed(2)} ms`
                  : '尚无延迟样本'
              }}
            </dd>
          </div>
        </dl>
        <p>成功率包含重放，排除处理中和在途请求；分母为零时不可计算。</p>
        <p class="muted">
          新订单速率是采集器启动以来的平均值。延迟单位为毫秒，仅测服务内购票处理，不含认证及网络；P95
          暂未采集，待压测验证。
        </p>
        <ul v-if="diagnostic.purchase.businessRejections">
          <li
            v-for="(count, code) in diagnostic.purchase.rejectionReasons"
            :key="code"
          >
            {{ reasons[code] ?? '其他业务拒绝' }}：{{ count }}
          </li>
        </ul>
        <p v-else>暂无业务拒绝。</p>
        <p class="muted">
          指标采集时间：<time :datetime="diagnostic.purchase.observedAt">{{
            date(diagnostic.purchase.observedAt)
          }}</time>
        </p>
      </section>
      <section
        class="card"
        aria-label="订单与库存统计"
        :aria-busy="statisticsBusy"
      >
        <h3>订单与库存统计</h3>
        <p class="muted">
          MySQL 持久化快照 ·
          确认订单为当前有效持有，取消数保留历史；汇总覆盖全部筛选结果，分页按票种展示。
        </p>
        <form class="filters" aria-label="统计筛选" @submit.prevent="apply">
          <label for="monitor-event-id"
            >活动 ID<input
              id="monitor-event-id"
              v-model="eventId"
              inputmode="numeric"
              :disabled="statisticsBusy"
              placeholder="全部活动"
          /></label>
          <label for="monitor-ticket-id"
            >票种 ID<input
              id="monitor-ticket-id"
              v-model="ticketTypeId"
              inputmode="numeric"
              :disabled="statisticsBusy"
              placeholder="全部票种"
          /></label>
          <button type="button" :disabled="statisticsBusy" @click="apply">
            应用筛选</button
          ><button type="button" :disabled="statisticsBusy" @click="clear">
            清空筛选
          </button>
        </form>
        <p v-if="statisticsBusy" role="status">正在读取订单统计…</p>
        <p v-if="statisticsError" role="alert">{{ statisticsError }}</p>
        <template v-if="statistics">
          <p>
            当前筛选：{{
              activeFilter.eventId === undefined
                ? '全部活动'
                : `活动 #${activeFilter.eventId}`
            }}
            ·
            {{
              activeFilter.ticketTypeId === undefined
                ? '全部票种'
                : `票种 #${activeFilter.ticketTypeId}`
            }}
          </p>
          <dl class="metrics">
            <div>
              <dt>总库存</dt>
              <dd>{{ statistics.totals.totalStock }}</dd>
            </div>
            <div>
              <dt>可售库存</dt>
              <dd data-testid="stat-available">
                {{ statistics.totals.availableStock }}
              </dd>
            </div>
            <div>
              <dt>确认订单</dt>
              <dd data-testid="stat-confirmed">
                {{ statistics.totals.confirmedOrders }}
              </dd>
            </div>
            <div>
              <dt>取消历史</dt>
              <dd data-testid="stat-cancelled">
                {{ statistics.totals.cancelledOrders }}
              </dd>
            </div>
          </dl>
          <p v-if="!statistics.items.length">暂无匹配票种（当前页）。</p>
          <div
            v-else
            class="table-scroll"
            tabindex="0"
            role="region"
            aria-label="票种统计明细"
          >
            <table>
              <caption>
                当前页票种统计
              </caption>
              <thead>
                <tr>
                  <th>活动 / 票种</th>
                  <th>活动状态</th>
                  <th>总库存</th>
                  <th>可售</th>
                  <th>确认</th>
                  <th>取消</th>
                  <th>核验</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in statistics.items" :key="row.ticketTypeId">
                  <td>
                    {{ row.eventName }} #{{ row.eventId }}<br />{{
                      row.ticketName
                    }}
                    #{{ row.ticketTypeId }}
                  </td>
                  <td>{{ eventStates[row.eventStatus] }}</td>
                  <td>{{ row.totalStock }}</td>
                  <td>{{ row.availableStock }}</td>
                  <td>{{ row.confirmedOrders }}</td>
                  <td>{{ row.cancelledOrders }}</td>
                  <td>
                    <strong
                      v-if="
                        row.availableStock > row.totalStock ||
                        row.availableStock + row.confirmedOrders !==
                          row.totalStock
                      "
                      role="alert"
                      >库存与确认订单不一致</strong
                    ><span v-else>库存账实相符</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="pager">
            <button
              :disabled="statisticsBusy || statistics.page === 0"
              @click="loadStatistics(statistics.page - 1)"
            >
              统计上一页</button
            ><span
              >第 {{ statistics.page + 1 }} 页 · 共
              {{ statistics.totalElements }} 个票种</span
            ><button
              :disabled="nextDisabled"
              @click="loadStatistics(statistics.page + 1)"
            >
              统计下一页
            </button>
          </div>
          <p class="muted">
            统计采集时间：<time :datetime="statistics.observedAt">{{
              date(statistics.observedAt)
            }}</time>
            · 不随进程清零，与运行计数口径不同。
          </p>
        </template>
      </section>
    </template>
  </section>
</template>

<style scoped>
.monitor {
  margin: 36px 0;
  min-width: 0;
}
.heading,
.pager,
.filters {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.heading {
  justify-content: space-between;
}
.monitor button {
  width: auto;
  min-height: 42px;
}
.card {
  padding: 24px;
  margin: 18px 0;
  border: 1px solid #dce1ea;
  border-radius: 16px;
  background: white;
  min-width: 0;
  overflow-wrap: anywhere;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr));
  gap: 18px;
  margin: 24px 0;
}
.metrics dt {
  color: #667085;
  font-size: 14px;
}
.metrics dd {
  margin: 8px 0 0;
  font-size: 23px;
  font-weight: 650;
}
.muted {
  color: #667085;
  font-size: 13px;
  line-height: 1.7;
}
.filters {
  align-items: end;
  margin: 20px 0;
}
.filters label {
  display: grid;
  gap: 8px;
  flex: 1 1 180px;
  min-width: 0;
}
.filters input {
  min-width: 0;
  width: 100%;
  padding: 10px;
  border: 1px solid #cfd4de;
  border-radius: 8px;
}
.table-scroll {
  overflow-x: auto;
  max-width: 100%;
}
table {
  width: 100%;
  border-collapse: collapse;
  min-width: 650px;
  font-size: 14px;
}
caption {
  text-align: left;
  margin-bottom: 12px;
  color: #667085;
}
th,
td {
  padding: 12px;
  text-align: left;
  border-bottom: 1px solid #e5e7eb;
}
.pager {
  margin-top: 18px;
}
[role='alert'] {
  color: #a62835;
}
@media (max-width: 600px) {
  .card {
    padding: 16px;
  }
  .metrics {
    gap: 14px;
  }
}
</style>
