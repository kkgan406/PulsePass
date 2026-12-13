<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import {
  ticketApi,
  TicketError,
  type EventView,
  type Page,
} from '../api/ticketing';
const emit = defineEmits<{ expired: [] }>();
const lifetime = new AbortController();
const listing = ref<Page<EventView> | null>(null);
const selected = ref<EventView | null>(null);
const busy = ref(false);
const blocked = ref(false);
const error = ref('');
const notice = ref('');
const form = reactive({
  name: '',
  description: '',
  location: '',
  eventStartsAt: '',
  saleStartsAt: '',
  saleEndsAt: '',
});
const ticketForm = reactive({ name: '', priceCent: '', totalStock: '' });
const editingTicket = ref<number | null>(null);
const frozen = computed(
  () =>
    busy.value ||
    blocked.value ||
    (selected.value !== null && selected.value.status !== 'DRAFT'),
);
const status = (value: string) =>
  ({ DRAFT: '草稿', PUBLISHED: '已发布', CLOSED: '已关闭' })[value] ?? value;
const localTime = (value: string) =>
  new Date(value)
    .toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' })
    .replace(' ', 'T')
    .slice(0, 16);
function newEvent() {
  if (busy.value || blocked.value) return;
  selected.value = null;
  Object.assign(form, {
    name: '',
    description: '',
    location: '',
    eventStartsAt: '',
    saleStartsAt: '',
    saleEndsAt: '',
  });
  resetTicket();
  notice.value = '';
}
function resetTicket() {
  editingTicket.value = null;
  Object.assign(ticketForm, { name: '', priceCent: '', totalStock: '' });
}
function select(event: EventView) {
  if (busy.value || blocked.value) return;
  selected.value = event;
  Object.assign(form, {
    name: event.name,
    description: event.description,
    location: event.location,
    eventStartsAt: localTime(event.eventStartsAt),
    saleStartsAt: localTime(event.saleStartsAt),
    saleEndsAt: localTime(event.saleEndsAt),
  });
  resetTicket();
}
function apply(event: EventView) {
  selected.value = event;
  if (listing.value) {
    const exists = listing.value.items.some((item) => item.id === event.id);
    listing.value.items = exists
      ? listing.value.items.map((item) => (item.id === event.id ? event : item))
      : [event, ...listing.value.items].slice(0, listing.value.size);
    if (!exists) listing.value.totalElements++;
  }
}
async function run(operation: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  notice.value = '';
  try {
    await operation();
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    const uncertain =
      !(failure instanceof TicketError) ||
      failure.status === 0 ||
      failure.status >= 500 ||
      failure.code === 'REQUEST_IN_PROGRESS';
    blocked.value = uncertain;
    error.value =
      (uncertain ? '结果尚未确认，请刷新管理列表并核对后再操作。' : '') +
      (failure instanceof TicketError
        ? failure.message +
          (failure.requestId ? `（请求 ${failure.requestId}）` : '')
        : '服务暂不可用');
    if (failure instanceof TicketError && failure.status === 401)
      emit('expired');
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}
async function load(page = 0, verify = false) {
  await run(async () => {
    const data = await ticketApi.adminEvents(page, lifetime.signal);
    if (lifetime.signal.aborted) return;
    listing.value = data;
    if (verify) {
      blocked.value = false;
      selected.value = null;
      resetTicket();
      notice.value = '列表已刷新，请核对是否已有该活动，再选择后续操作。';
    }
  });
}
function utc(value: string) {
  const instant = new Date(`${value}+08:00`);
  if (!value || !Number.isFinite(instant.getTime()))
    throw new TicketError('请填写有效的北京时间', 400, 'INVALID_TIME');
  return instant.toISOString();
}
async function saveEvent() {
  if (frozen.value) return;
  await run(async () => {
    if (!form.name.trim() || !form.location.trim())
      throw new TicketError('请填写活动名称和地点', 400, 'INVALID_FIELDS');
    const input = {
      name: form.name,
      description: form.description,
      location: form.location,
      eventStartsAt: utc(form.eventStartsAt),
      saleStartsAt: utc(form.saleStartsAt),
      saleEndsAt: utc(form.saleEndsAt),
    };
    if (Date.parse(input.saleStartsAt) >= Date.parse(input.saleEndsAt))
      throw new TicketError(
        '售票结束时间必须晚于售票开始时间，请修改后重试',
        400,
        'INVALID_EVENT_SCHEDULE',
      );
    if (Date.parse(input.saleEndsAt) > Date.parse(input.eventStartsAt))
      throw new TicketError(
        '售票结束时间不能晚于活动开始时间，请修改后重试',
        400,
        'INVALID_EVENT_SCHEDULE',
      );
    const result = selected.value
      ? await ticketApi.editEvent(selected.value.id, input, lifetime.signal)
      : await ticketApi.createEvent(input, lifetime.signal);
    if (lifetime.signal.aborted) return;
    apply(result);
    notice.value = '草稿已保存';
  });
}
async function saveTicket() {
  if (frozen.value || !selected.value) return;
  await run(async () => {
    const price = Number(ticketForm.priceCent);
    const stock = Number(ticketForm.totalStock);
    if (
      !ticketForm.name.trim() ||
      !/^\d+$/.test(ticketForm.priceCent) ||
      !/^\d+$/.test(ticketForm.totalStock) ||
      !Number.isSafeInteger(price) ||
      !Number.isSafeInteger(stock) ||
      stock < 1
    )
      throw new TicketError(
        '票价须为非负整数分，库存须为正整数',
        400,
        'INVALID_TICKET',
      );
    const input = {
      name: ticketForm.name,
      priceCent: price,
      totalStock: stock,
    };
    const parent = selected.value!;
    const result = editingTicket.value
      ? await ticketApi.editTicket(
          parent.id,
          editingTicket.value,
          input,
          lifetime.signal,
        )
      : await ticketApi.addTicket(parent.id, input, lifetime.signal);
    if (lifetime.signal.aborted) return;
    apply({
      ...parent,
      ticketTypes: editingTicket.value
        ? parent.ticketTypes.map((item) =>
            item.id === result.id ? result : item,
          )
        : [...parent.ticketTypes, result],
    });
    resetTicket();
    notice.value = '票种已保存';
  });
}
async function transition(action: 'publish' | 'close') {
  if (!selected.value || blocked.value) return;
  const id = selected.value.id;
  await run(async () => {
    const result = await ticketApi[action](id, lifetime.signal);
    if (lifetime.signal.aborted) return;
    apply(result);
    notice.value = action === 'publish' ? '活动已发布' : '活动已关闭';
  });
}
onMounted(() => void load());
onBeforeUnmount(() => lifetime.abort());
</script>
<template>
  <section class="admin-workspace" aria-label="活动管理" :aria-busy="busy">
    <div class="toolbar">
      <h2>活动管理</h2>
      <button :disabled="busy" @click="load(listing?.page ?? 0, true)">
        刷新管理列表</button
      ><button :disabled="busy || blocked" @click="newEvent">新建活动</button>
    </div>
    <p v-if="busy" role="status">正在处理…</p>
    <p v-if="error" role="alert" class="error-message">{{ error }}</p>
    <p v-if="notice" role="status" class="notice-message">{{ notice }}</p>
    <p v-if="listing && !listing.items.length">暂无管理活动，请创建草稿。</p>
    <ul class="admin-list">
      <li v-for="event in listing?.items" :key="event.id">
        <strong>{{ event.name }}</strong> · {{ status(event.status) }}
        <button :disabled="busy || blocked" @click="select(event)">
          管理此活动
        </button>
      </li>
    </ul>
    <div v-if="listing" class="toolbar">
      <button
        :disabled="busy || listing.page === 0"
        @click="load(listing.page - 1)"
      >
        上一页管理活动</button
      ><span
        >第 {{ listing.page + 1 }} 页 · 共 {{ listing.totalElements }} 场</span
      ><button
        :disabled="
          busy || (listing.page + 1) * listing.size >= listing.totalElements
        "
        @click="load(listing.page + 1)"
      >
        下一页管理活动
      </button>
    </div>
    <h3>
      {{
        selected
          ? `编辑活动 · ${selected.id} · ${status(selected.status)}`
          : '创建活动草稿'
      }}
    </h3>
    <p>以下时间均为北京时间。发布后活动与票种配置冻结。</p>
    <p id="admin-schedule-help">
      时间顺序：售票开始 &lt; 售票结束 ≤
      活动开始。例如：12月13日10:35开售，10:36停售，12月14日10:35开始活动。
    </p>
    <p
      v-if="selected?.status === 'CLOSED'"
      class="readonly-notice"
      role="status"
    >
      该活动已关闭，活动时间和票种配置不能再修改。请点击“新建活动”创建可编辑的草稿。
    </p>
    <p
      v-else-if="selected?.status === 'PUBLISHED'"
      class="readonly-notice"
      role="status"
    >
      该活动已发布，活动时间和票种配置已冻结。仍可关闭活动；如需其他配置，请点击“新建活动”。
    </p>
    <form aria-label="活动表单" class="admin-form" @submit.prevent="saveEvent">
      <label for="admin-event-name"
        >活动名称<input
          id="admin-event-name"
          v-model="form.name"
          required
          maxlength="200"
          :disabled="frozen"
      /></label>
      <label for="admin-location"
        >地点<input
          id="admin-location"
          v-model="form.location"
          required
          maxlength="255"
          :disabled="frozen"
      /></label>
      <label for="admin-description"
        >描述<textarea
          id="admin-description"
          v-model="form.description"
          maxlength="4000"
          :disabled="frozen"
        ></textarea>
      </label>
      <label for="admin-sale-start"
        >售票开始<input
          id="admin-sale-start"
          v-model="form.saleStartsAt"
          type="datetime-local"
          aria-describedby="admin-schedule-help"
          required
          :disabled="frozen"
      /></label>
      <label for="admin-sale-end"
        >售票结束<input
          id="admin-sale-end"
          v-model="form.saleEndsAt"
          type="datetime-local"
          aria-describedby="admin-schedule-help"
          required
          :disabled="frozen"
      /></label>
      <label for="admin-event-start"
        >活动开始<input
          id="admin-event-start"
          v-model="form.eventStartsAt"
          type="datetime-local"
          aria-describedby="admin-schedule-help"
          required
          :disabled="frozen"
      /></label>
      <button :disabled="frozen" type="submit">
        {{ selected ? '保存草稿' : '创建草稿' }}
      </button>
    </form>
    <template v-if="selected">
      <h3>票种配置</h3>
      <ul class="admin-list">
        <li v-for="ticket in selected.ticketTypes" :key="ticket.id">
          {{ ticket.name }} · {{ ticket.priceCent }} 分 · 库存
          {{ ticket.availableStock }}/{{ ticket.totalStock }}
          <button
            :disabled="frozen"
            @click="
              editingTicket = ticket.id;
              Object.assign(ticketForm, {
                name: ticket.name,
                priceCent: String(ticket.priceCent),
                totalStock: String(ticket.totalStock),
              });
            "
          >
            编辑票种
          </button>
        </li>
      </ul>
      <form
        aria-label="票种表单"
        class="admin-form"
        @submit.prevent="saveTicket"
      >
        <label for="admin-ticket-name"
          >票种名称<input
            id="admin-ticket-name"
            v-model="ticketForm.name"
            required
            maxlength="100"
            :disabled="frozen"
        /></label>
        <label for="admin-ticket-price"
          >票价（分）<input
            id="admin-ticket-price"
            v-model="ticketForm.priceCent"
            inputmode="numeric"
            required
            :disabled="frozen"
        /></label>
        <label for="admin-ticket-stock"
          >总库存<input
            id="admin-ticket-stock"
            v-model="ticketForm.totalStock"
            inputmode="numeric"
            required
            :disabled="frozen"
        /></label>
        <button type="submit" :disabled="frozen">
          {{ editingTicket ? '保存票种' : '添加票种' }}</button
        ><button type="button" :disabled="frozen" @click="resetTicket">
          清空票种表单
        </button>
      </form>
      <div class="toolbar">
        <button
          v-if="selected.status === 'DRAFT'"
          :disabled="busy || blocked"
          @click="transition('publish')"
        >
          发布活动</button
        ><button
          v-if="selected.status === 'PUBLISHED'"
          :disabled="busy || blocked"
          @click="transition('close')"
        >
          关闭活动
        </button>
      </div>
    </template>
  </section>
</template>
<style scoped>
.admin-workspace {
  color-scheme: light;
  border-top: 1px solid #dce1ea;
  padding-top: 24px;
  margin: 30px 0;
}
.admin-workspace button {
  width: auto;
  min-height: 42px;
}
.toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  margin: 18px 0;
}
.admin-list {
  padding: 0;
  list-style: none;
}
.admin-list li {
  background: white;
  border: 1px solid #dce1ea;
  border-radius: 12px;
  padding: 16px;
  margin: 12px 0;
  overflow-wrap: anywhere;
}
.admin-list button {
  margin: 8px 12px;
}
.admin-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr));
  gap: 18px;
  padding: 22px;
  border: 1px solid #dce1ea;
  border-radius: 16px;
  background: white;
}
.admin-form label {
  display: grid;
  gap: 8px;
  min-width: 0;
}
.admin-form input,
.admin-form textarea {
  color: #182235;
  background: #fff;
  width: 100%;
  border: 1px solid #cfd4de;
  border-radius: 8px;
  padding: 10px;
  min-width: 0;
  font: inherit;
}
.readonly-notice {
  padding: 14px 18px;
  background: #eef2ff;
  border-left: 4px solid #4454b8;
  border-radius: 8px;
  line-height: 1.7;
}
.admin-workspace button:disabled,
.admin-form input:disabled,
.admin-form textarea:disabled {
  cursor: not-allowed;
  color: #667085;
  background: #f2f4f7;
  border-color: #d0d5dd;
  opacity: 1;
  -webkit-text-fill-color: #667085;
}
.admin-workspace[aria-busy='true'] button:disabled {
  cursor: wait;
}
</style>
