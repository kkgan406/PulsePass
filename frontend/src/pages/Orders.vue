<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { orders } from '../api/orders'
import { activity } from '../api/activities'
import { cancelAndRefresh, orderStatus } from '../api/order-actions'
import { ApiError, message } from '../api/http'
import type { Order } from '../api/types'
import { useSession } from '../stores/session'
import { useRouter } from 'vue-router'
const session=useSession(),router=useRouter(),items=ref<Order[]>([]),starts=ref<Record<number,string>>({}),loading=ref(true),error=ref(''),busy=ref<number|null>(null),page=ref(0)
async function load(){loading.value=true;error.value='';try{items.value=await orders(page.value);starts.value={};const ids=[...new Set(items.value.filter(o=>o.status==='CONFIRMED').map(o=>o.activityId))];await Promise.all(ids.map(async id=>{try{starts.value[id]=(await activity(String(id))).startsAt}catch{/* hide cancellation when deadline is unknown */}}))}catch(e){if(e instanceof ApiError&&e.status===401){session.user=null;await router.push('/login')}else error.value=message(e)}finally{loading.value=false}}
async function cancelOrder(o:Order){if(!session.user || busy.value!==null || !window.confirm('确定取消此订单吗？'))return;busy.value=o.orderId;error.value='';try{await cancelAndRefresh(o.orderId,session.user.userId,load)}catch(e){error.value=message(e)}finally{busy.value=null}}
const status=orderStatus
const cancellable=(o:Order)=>o.status==='CONFIRMED' && !!starts.value[o.activityId] && new Date(starts.value[o.activityId]!).getTime()>Date.now()
onMounted(load)
</script>
<template><div class="container page orders-page"><div class="eyebrow muted">YOUR COLLECTION / 我的订单</div><div class="section-head"><div><h1 class="page-title">每一次期待，<br><em>都有迹可循。</em></h1><p>在这里查看和管理你的预订。</p></div><button class="outline" @click="load">↻ 刷新订单</button></div><div v-if="error" class="alert" role="alert">{{ error }}</div><div v-if="loading" class="state">正在加载订单…</div><div v-else-if="!items.length" class="state">还没有订单。 <RouterLink to="/">去发现活动 →</RouterLink></div><div v-else class="order-list"><article v-for="o in items" :key="o.orderId" class="order-card"><div class="order-icon">✳</div><div class="order-main"><div class="order-meta">ORDER / {{ o.orderId }} <span :class="['status',o.status==='CONFIRMED'?'active':'']">{{ status(o.status) }}</span></div><h3>活动 #{{ o.activityId }} <span>· 票种 #{{ o.ticketTypeId }}</span></h3><p>下单时间 {{ new Date(o.createdAt).toLocaleString('zh-CN') }}</p><RouterLink :to="`/activities/${o.activityId}`">查看活动 ↗</RouterLink></div><div class="order-side"><small>订单金额</small><strong>¥{{ Number(o.priceSnapshot).toFixed(2) }}</strong><button v-if="cancellable(o)" class="outline" :disabled="busy!==null" @click="cancelOrder(o)">{{ busy===o.orderId?'处理中…':'取消订单' }}</button></div></article></div><div class="pagination"><button :disabled="page===0||loading" @click="page--;load()">← 上一页</button><span>第 {{ page+1 }} 页</span><button :disabled="items.length<50||loading" @click="page++;load()">下一页 →</button></div></div></template>
