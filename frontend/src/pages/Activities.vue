<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { activities } from '../api/activities'
import { message } from '../api/http'
import type { Activity } from '../api/types'
const items=ref<Activity[]>([]), loading=ref(true), error=ref(''), page=ref(0)
async function load(){loading.value=true;error.value='';try{items.value=await activities(page.value)}catch(e){error.value=message(e)}finally{loading.value=false}}
function date(s:string){return new Intl.DateTimeFormat('zh-CN',{month:'2-digit',day:'2-digit',weekday:'short'}).format(new Date(s))}
onMounted(load)
</script>
<template><div class="container"><section class="hero"><div class="hero-copy"><div class="eyebrow"><span class="dot"></span> DISCOVER SOMETHING REAL</div><h1>下一场精彩，<br><em>就在现场。</em></h1><p>从日常抽身，走进真实的声音、人群与瞬间。<br>找到值得期待的活动，轻松预订你的席位。</p><a href="#events" class="button dark">探索活动 <span>↗</span></a><div class="hero-foot">YOUR NEXT MEMORY STARTS HERE <span>✳</span></div></div><div class="hero-art" aria-hidden="true"><div class="art-orbit orbit-one"></div><div class="art-orbit orbit-two"></div><span class="art-star">✳</span><span class="art-words">FEEL<br>THE<br>MOMENT<span>.</span></span><div class="art-stamp">PULSEPASS<br>LIVE / 001</div><span class="art-bottom">GOOD MOMENTS ARE MEANT TO BE SHARED ↗</span></div></section>
<section id="events" class="event-section"><div class="section-head"><div><div class="eyebrow muted">THE LINEUP / 活动一览</div><h2>发现下一场<span>精彩。</span></h2><p>挑选感兴趣的活动，查看票种与实时余量。</p></div><span class="section-index">01 / EXPLORE</span></div>
<div v-if="loading" class="state">正在加载活动…</div><div v-else-if="error" class="state error" role="alert">{{ error }} <button @click="load">重试</button></div><div v-else-if="!items.length" class="state">这一页暂时没有活动，稍后再来看看。</div>
<div v-else class="event-grid"><RouterLink v-for="(item,i) in items" :key="item.id" :to="`/activities/${item.id}`" class="event-card"><div class="card-art" :class="`art-${i%3}`"><span class="card-tag">{{ item.status === 'ON_SALE' ? '正在售票' : item.status }}</span><span class="card-symbol">{{ ['✳','◒','✦'][i%3] }}</span><span class="card-caption">PULSEPASS / LIVE EXPERIENCE</span></div><div class="card-body"><div class="card-meta"><span>{{ date(item.startsAt) }}</span><span>NO. {{ String(item.id).padStart(3,'0') }}</span></div><h3>{{ item.name }}</h3><div class="card-link">查看活动详情 <span>↗</span></div></div></RouterLink></div>
<div class="pagination"><button :disabled="page===0 || loading" @click="page--;load()">← 上一页</button><span>第 {{ page+1 }} 页</span><button :disabled="items.length<20 || loading" @click="page++;load()">下一页 →</button></div></section></div></template>
