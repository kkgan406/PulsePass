<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useSession } from '../stores/session'
import { ApiError, message } from '../api/http'
const username=ref(''),password=ref(''),loading=ref(false),error=ref(''),session=useSession(),route=useRoute(),router=useRouter()
async function submit(){if(!username.value.trim()||!password.value){error.value='请输入账号和密码。';return}loading.value=true;error.value='';try{await session.signIn(username.value.trim(),password.value);password.value='';const next=typeof route.query.next==='string' && route.query.next.startsWith('/') && !route.query.next.startsWith('//')?route.query.next:'/';await router.push(next)}catch(e){password.value='';error.value=e instanceof ApiError && e.status===401?'账号或密码不正确。':message(e)}finally{loading.value=false}}
</script>
<template><div class="container login-page"><div class="login-intro"><div class="eyebrow">WELCOME TO PULSEPASS</div><h1>好时刻，<br><em>从这里开始。</em></h1><p>登录后查看订单，预订属于你的下一场体验。</p><div class="login-decoration">✳</div><small>YOUR PASS TO WHAT MOVES YOU.</small></div><div class="login-panel"><div class="eyebrow muted">YOUR ACCOUNT / 账号</div><h2>欢迎回来</h2><p>登录你的 PulsePass 账号</p><form @submit.prevent="submit"><label>账号<input v-model="username" autocomplete="username" placeholder="请输入账号" required></label><label>密码<input v-model="password" type="password" autocomplete="current-password" placeholder="请输入密码" required></label><div v-if="error" class="alert" role="alert">{{ error }}</div><button class="button dark full" :disabled="loading">{{ loading ? '登录中…' : '登录' }} <span>↗</span></button></form><div class="form-note">登录即表示你可以安全地管理自己的订单。</div></div></div></template>
