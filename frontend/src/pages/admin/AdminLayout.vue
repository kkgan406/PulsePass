<script setup lang="ts">
import { useSession } from '../../stores/session'
import { useAdmin } from '../../stores/admin'
import { useRouter } from 'vue-router'
import { watch } from 'vue'
const session=useSession(),admin=useAdmin(),router=useRouter()
async function logout(){admin.clear();try{await session.signOut()}finally{await router.push('/login')}}
watch(()=>session.user?.role,role=>{if(!role)void router.replace('/login');else if(role!=='ADMIN')void router.replace('/forbidden')},{flush:'sync'})
</script>
<template><div class="admin-shell"><aside class="admin-sidebar"><div class="admin-side-title"><span>✳</span> PULSEPASS <small>OPERATIONS</small></div><p class="admin-side-caption">WORKSPACE / 工作台</p><nav><RouterLink to="/admin/dashboard">◫ <span>运营概览</span></RouterLink><RouterLink to="/admin/agent">✧ <span>智能诊断</span></RouterLink></nav><div class="admin-side-bottom"><span class="local-chip">● LOCAL DEMO</span><p>本地受控环境<br>模型输出需要人工判断</p><RouterLink to="/">← 返回购票端</RouterLink></div></aside><div class="admin-main"><div class="admin-top"><span>OPERATIONS / 工作台</span><div><span class="admin-user">{{ session.user?.username }}</span><button @click="logout">退出</button></div></div><RouterView /></div></div></template>
