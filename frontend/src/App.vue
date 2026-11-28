<script setup lang="ts">
import { useSession } from './stores/session'
import { useRouter } from 'vue-router'
import { ref } from 'vue'
import { message } from './api/http'
const session=useSession(), router=useRouter(), error=ref('')
async function logout(){try{await session.signOut();await router.push('/')}catch(e){error.value=message(e)}}
</script>
<template>
  <div class="site"><header class="header"><div class="header-inner">
    <RouterLink to="/" class="brand"><span class="brand-mark">✳</span> pulse<span>pass</span><small>LIVE EXPERIENCES</small></RouterLink>
    <nav aria-label="主导航"><RouterLink to="/" class="nav-link">探索活动</RouterLink><RouterLink to="/orders" class="nav-link">我的订单</RouterLink><RouterLink v-if="session.user?.role==='ADMIN'" to="/admin" class="nav-link">运营管理</RouterLink></nav>
    <div class="account"><template v-if="session.user"><span class="account-name">{{ session.user.username }}</span><button class="text-button" @click="logout">退出</button></template><RouterLink v-else to="/login" class="login-link">登录 <span>↗</span></RouterLink></div>
  </div></header><div v-if="error" class="alert container" role="alert">{{ error }}</div><main><RouterView /></main><footer><div class="footer-inner"><div><span class="footer-brand">✳ pulsepass</span><p>把期待，留给下一次现场。</p></div><div class="footer-note">MADE FOR THE MOMENTS<br><span>© PulsePass</span></div></div></footer></div>
</template>
