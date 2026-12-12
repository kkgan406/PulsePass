<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import type { AuthUser } from '../api/auth';
import {
  ticketApi,
  TicketError,
  type EventView,
  type Order,
  type Page,
  type Receipt,
} from '../api/ticketing';
const props = defineProps<{ user: AuthUser | null }>();
const emit = defineEmits<{ expired: [] }>();
const lifetime = new AbortController();
const tab = ref<'events' | 'orders'>('events');
const events = ref<Page<EventView> | null>(null);
const orders = ref<Page<Order> | null>(null);
const detail = ref<EventView | null>(null);
const orderDetail = ref<Order | null>(null);
const busy = ref(false);
const error = ref('');
const intent = ref<{ ticket: number; key: string } | null>(null);
const receipt = ref<Receipt | null>(null);
const purchaseError = ref('');
const uncertain = ref(false);
const cancelId = ref<string | null>(null);
const cancelUnknown = ref(false);
const cancelMessage = ref('');
const labels: Record<string, string> = {
  DRAFT: '草稿',
  CLOSED: '已关闭',
  NOT_STARTED: '尚未开售',
  ENDED: '售票已结束',
  SOLD_OUT: '已售罄',
  ON_SALE: '正在售票',
};
const money = (cent: number) =>
  `¥${Math.floor(cent / 100)}.${String(cent % 100).padStart(2, '0')}`;
const date = (value: string) =>
  new Date(value).toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    hour12: false,
  });
function message(failure: unknown): string {
  if (failure instanceof TicketError) {
    if (failure.status === 401) emit('expired');
    return (
      failure.message +
      (failure.requestId ? `（请求 ${failure.requestId}）` : '')
    );
  }
  return '暂时无法完成操作，请保留原操作重试';
}
function unknown(failure: unknown) {
  return (
    !(failure instanceof TicketError) ||
    failure.status === 0 ||
    failure.status >= 500 ||
    failure.code === 'REQUEST_IN_PROGRESS'
  );
}
async function loadEvents(page = 0) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    const data = await ticketApi.events(page, lifetime.signal);
    if (!lifetime.signal.aborted) events.value = data;
  } catch (failure) {
    if (!lifetime.signal.aborted) error.value = message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
async function selectEvent(id: number) {
  if (busy.value || uncertain.value) return;
  busy.value = true;
  error.value = '';
  detail.value = null;
  try {
    const data = await ticketApi.event(id, lifetime.signal);
    if (!lifetime.signal.aborted) detail.value = data;
  } catch (failure) {
    if (!lifetime.signal.aborted) error.value = message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
async function loadOrders(page = 0) {
  if (busy.value || props.user?.role !== 'USER') return;
  tab.value = 'orders';
  busy.value = true;
  error.value = '';
  try {
    const data = await ticketApi.orders(page, lifetime.signal);
    if (!lifetime.signal.aborted) orders.value = data;
  } catch (failure) {
    if (!lifetime.signal.aborted) error.value = message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
async function purchase(ticket?: number) {
  if (busy.value || props.user?.role !== 'USER') return;
  if (!intent.value && ticket)
    intent.value = { ticket, key: crypto.randomUUID() };
  if (!intent.value) return;
  busy.value = true;
  purchaseError.value = '';
  try {
    const data = await ticketApi.purchase(
      intent.value.ticket,
      intent.value.key,
      lifetime.signal,
    );
    if (lifetime.signal.aborted) return;
    receipt.value = data;
    uncertain.value = false;
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    uncertain.value = unknown(failure);
    purchaseError.value =
      (uncertain.value ? '购票结果尚未确认。' : '') + message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
function newIntent() {
  if (busy.value || uncertain.value) return;
  intent.value = null;
  receipt.value = null;
  purchaseError.value = '';
}
async function readOrder(id: string) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    const data = await ticketApi.order(id, lifetime.signal);
    if (!lifetime.signal.aborted) orderDetail.value = data;
  } catch (failure) {
    if (!lifetime.signal.aborted) error.value = message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
async function cancel(id: string) {
  if (busy.value || (cancelUnknown.value && cancelId.value !== id)) return;
  busy.value = true;
  cancelId.value = id;
  cancelMessage.value = '';
  try {
    const result = await ticketApi.cancel(id, lifetime.signal);
    if (lifetime.signal.aborted) return;
    if (orders.value)
      orders.value.items = orders.value.items.map((item) =>
        item.orderId === id ? result : item,
      );
    if (orderDetail.value?.orderId === id) orderDetail.value = result;
    cancelUnknown.value = false;
    cancelId.value = null;
    cancelMessage.value = '取消成功，库存已归还。';
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    cancelUnknown.value = unknown(failure);
    cancelMessage.value =
      (cancelUnknown.value ? '取消结果尚未确认。' : '') + message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
onMounted(() => void loadEvents());
onBeforeUnmount(() => lifetime.abort());
</script>
<template>
  <section class="workspace" aria-label="活动与购票" :aria-busy="busy">
    <nav class="actions" aria-label="票务导航">
      <button :disabled="busy" @click="tab = 'events'">浏览活动</button>
      <button
        v-if="user?.role === 'USER'"
        :disabled="busy"
        @click="loadOrders()"
      >
        我的订单
      </button>
    </nav>
    <p v-if="busy" role="status">正在加载或提交，请稍候…</p>
    <p v-if="error" role="alert" class="error-message">{{ error }}</p>
    <template v-if="tab === 'events'">
      <div class="section-heading">
        <h2>发现活动</h2>
        <button :disabled="busy" @click="loadEvents(events?.page ?? 0)">
          刷新活动
        </button>
      </div>
      <p v-if="events && !events.items.length">暂无活动</p>
      <div class="event-grid">
        <article
          v-for="event in events?.items"
          :key="event.id"
          class="ticket-card"
        >
          <span class="badge">{{ labels[event.salesStatus] }}</span>
          <h3>{{ event.name }}</h3>
          <p>{{ event.location }}</p>
          <p>{{ date(event.eventStartsAt) }}（北京时间）</p>
          <button :disabled="busy || uncertain" @click="selectEvent(event.id)">
            查看详情
          </button>
        </article>
      </div>
      <div v-if="events" class="actions">
        <button
          :disabled="busy || events.page === 0"
          @click="loadEvents(events.page - 1)"
        >
          上一页活动
        </button>
        <span
          >第 {{ events.page + 1 }} 页 · 共 {{ events.totalElements }} 场</span
        >
        <button
          :disabled="
            busy || (events.page + 1) * events.size >= events.totalElements
          "
          @click="loadEvents(events.page + 1)"
        >
          下一页活动
        </button>
      </div>
      <article v-if="detail" class="detail-card" aria-label="活动详情">
        <h2>{{ detail.name }}</h2>
        <p>{{ detail.description }}</p>
        <p>{{ detail.location }}</p>
        <p>活动时间：{{ date(detail.eventStartsAt) }}（北京时间）</p>
        <p>
          售票：{{ date(detail.saleStartsAt) }} — {{ date(detail.saleEndsAt) }}
        </p>
        <p>
          {{ labels[detail.salesStatus] }} · 更新于
          {{ date(detail.observedAt) }}
        </p>
        <p v-if="!user">请先登录后购票。</p>
        <p v-else-if="user.role === 'ADMIN'">管理员账号仅可管理活动。</p>
        <ul class="plain-list">
          <li
            v-for="ticket in detail.ticketTypes"
            :key="ticket.id"
            class="ticket-row"
          >
            <div>
              <strong>{{ ticket.name }} · {{ money(ticket.priceCent) }}</strong>
              <p>
                可售 {{ ticket.availableStock }} / {{ ticket.totalStock }} 张
              </p>
            </div>
            <button
              v-if="user?.role === 'USER' && !intent"
              :disabled="busy || !detail.purchasable || !ticket.purchasable"
              @click="purchase(ticket.id)"
            >
              购买{{ ticket.name }}
            </button>
          </li>
        </ul>
        <p class="muted">展示库存仅供参考，最终以购票结果为准。</p>
      </article>
      <section v-if="intent" class="detail-card" aria-label="购票结果">
        <p v-if="receipt" role="status">
          购票成功 · {{ receipt.orderId }} ·
          {{
            money(receipt.amountCent)
          }}。这是成交结果，当前状态请在“我的订单”确认。
        </p>
        <p v-if="purchaseError" role="alert">{{ purchaseError }}</p>
        <div class="actions">
          <button v-if="!receipt" :disabled="busy" @click="purchase()">
            {{ busy ? '正在购票…' : '重试原购票' }}
          </button>
          <button v-if="!uncertain && !busy" @click="newIntent">
            发起新的购票
          </button>
        </div>
      </section>
    </template>
    <template v-else>
      <div class="section-heading">
        <h2>我的订单</h2>
        <button :disabled="busy" @click="loadOrders(orders?.page ?? 0)">
          刷新订单
        </button>
      </div>
      <p v-if="orders && !orders.items.length">暂无订单</p>
      <ul class="plain-list">
        <li
          v-for="order in orders?.items"
          :key="order.orderId"
          class="ticket-card"
        >
          <h3>{{ order.orderId }}</h3>
          <p>
            票种 {{ order.ticketTypeId }} · {{ money(order.amountCent) }} ·
            {{ order.status === 'CONFIRMED' ? '已确认' : '已取消' }}
          </p>
          <p>创建于 {{ date(order.createdAt) }}（北京时间）</p>
          <p v-if="order.cancelledAt">取消于 {{ date(order.cancelledAt) }}</p>
          <div class="actions">
            <button :disabled="busy" @click="readOrder(order.orderId)">
              查看订单
            </button>
            <button
              v-if="order.status === 'CONFIRMED' && !cancelUnknown"
              :disabled="busy"
              @click="cancel(order.orderId)"
            >
              取消订单
            </button>
          </div>
        </li>
      </ul>
      <p v-if="cancelMessage" role="status">{{ cancelMessage }}</p>
      <button
        v-if="cancelUnknown && cancelId"
        :disabled="busy"
        @click="cancel(cancelId)"
      >
        重试取消
      </button>
      <article v-if="orderDetail" class="detail-card" aria-label="订单详情">
        <h3>订单详情 · {{ orderDetail.orderId }}</h3>
        <p>
          {{ orderDetail.status === 'CONFIRMED' ? '已确认' : '已取消' }} ·
          {{ money(orderDetail.amountCent) }}
        </p>
        <p v-if="orderDetail.cancelledAt">
          首次取消时间：{{ date(orderDetail.cancelledAt) }}
        </p>
      </article>
      <div v-if="orders" class="actions">
        <button
          :disabled="busy || orders.page === 0"
          @click="loadOrders(orders.page - 1)"
        >
          上一页订单</button
        ><span
          >第 {{ orders.page + 1 }} 页 · 共 {{ orders.totalElements }} 笔</span
        ><button
          :disabled="
            busy || (orders.page + 1) * orders.size >= orders.totalElements
          "
          @click="loadOrders(orders.page + 1)"
        >
          下一页订单
        </button>
      </div>
    </template>
  </section>
</template>
<style scoped>
.workspace {
  margin: 24px 0 44px;
}
.workspace button {
  width: auto;
  min-height: 42px;
}
.actions,
.section-heading,
.ticket-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.actions {
  justify-content: flex-start;
  margin: 18px 0;
}
.event-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr));
  gap: 18px;
}
.ticket-card,
.detail-card {
  border: 1px solid #dce1ea;
  border-radius: 16px;
  padding: 24px;
  margin: 16px 0;
  background: white;
  overflow-wrap: anywhere;
}
.ticket-card p,
.detail-card p {
  line-height: 1.8;
}
.badge {
  background: #edf1ff;
  color: #303eaa;
  padding: 6px 10px;
  border-radius: 20px;
  font-size: 13px;
}
.plain-list {
  list-style: none;
  padding: 0;
}
.ticket-row {
  border-top: 1px solid #e5e7eb;
  padding: 18px 0;
}
.muted {
  color: #667085;
  font-size: 13px;
}
</style>
