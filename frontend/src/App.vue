<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { authApi, AuthError, type AuthUser } from './api/auth';
import TicketingPanel from './components/TicketingPanel.vue';
import AdminPanel from './components/AdminPanel.vue';
import MonitoringPanel from './components/MonitoringPanel.vue';
import AgentPanel from './components/AgentPanel.vue';

const phase = ref<'checking' | 'anonymous' | 'authenticated' | 'unknown'>(
  'checking',
);
const user = ref<AuthUser | null>(null);
const username = ref('');
const password = ref('');
const busy = ref(false);
const error = ref('');
const notice = ref('');
const lifetime = new AbortController();

function message(failure: unknown): string {
  return failure instanceof AuthError
    ? failure.message
    : '暂时无法完成操作，请重试';
}

function definitiveRejection(failure: unknown): boolean {
  return (
    failure instanceof AuthError &&
    failure.code !== 'INVALID_RESPONSE' &&
    ([401, 403, 409].includes(failure.status) ||
      failure.code === 'AUTH_UNAVAILABLE')
  );
}

async function checkSession() {
  if (busy.value) return;
  busy.value = true;
  phase.value = 'checking';
  error.value = '';
  notice.value = '';
  try {
    const current = await authApi.currentUser(lifetime.signal);
    if (lifetime.signal.aborted) return;
    user.value = current;
    phase.value = current ? 'authenticated' : 'anonymous';
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    user.value = null;
    phase.value = 'unknown';
    error.value = message(failure);
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}

async function login() {
  if (busy.value || phase.value !== 'anonymous') return;
  if (!username.value.trim() || !password.value) {
    error.value = '请输入账号和密码';
    return;
  }
  busy.value = true;
  error.value = '';
  notice.value = '';
  const secret = password.value;
  password.value = '';
  try {
    const current = await authApi.login(
      username.value.trim(),
      secret,
      lifetime.signal,
    );
    if (lifetime.signal.aborted) return;
    user.value = current;
    username.value = '';
    phase.value = 'authenticated';
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    user.value = null;
    if (definitiveRejection(failure)) {
      error.value = message(failure);
    } else {
      phase.value = 'unknown';
      error.value = '登录结果尚未确认，请重新检查登录状态';
    }
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}

async function logout() {
  if (busy.value || phase.value !== 'authenticated') return;
  busy.value = true;
  error.value = '';
  notice.value = '';
  try {
    await authApi.logout(lifetime.signal);
    if (lifetime.signal.aborted) return;
    user.value = null;
    phase.value = 'anonymous';
    notice.value = '已退出登录';
  } catch (failure) {
    if (lifetime.signal.aborted) return;
    if (failure instanceof AuthError && failure.status === 401) {
      user.value = null;
      phase.value = 'anonymous';
      notice.value = '会话已失效，请重新登录';
    } else if (definitiveRejection(failure)) {
      error.value = message(failure);
    } else {
      user.value = null;
      phase.value = 'unknown';
      error.value = '退出结果尚未确认，请重新检查登录状态';
    }
  } finally {
    if (!lifetime.signal.aborted) busy.value = false;
  }
}

onMounted(() => void checkSession());
onBeforeUnmount(() => lifetime.abort());
</script>

<template>
  <div class="page-shell">
    <header class="site-header">
      <span class="brand-mark" aria-hidden="true">P</span>
      <div>
        <h1>PulsePass</h1>
        <p>活动票务</p>
      </div>
    </header>

    <main
      class="login-layout"
      :class="{ 'signed-in': phase === 'authenticated' }"
    >
      <section class="introduction" aria-label="平台介绍">
        <p class="eyebrow">LIVE IN THE MOMENT</p>
        <h2>为值得期待的<br />每一刻，留张票。</h2>
        <p class="intro-copy">从心动到现场，让每一次相聚都值得期待。</p>
      </section>

      <section class="account-card" aria-label="账号登录" :aria-busy="busy">
        <template v-if="phase === 'checking'">
          <h2>连接你的精彩</h2>
          <p role="status" class="supporting-text">正在确认登录状态…</p>
        </template>

        <template v-else-if="phase === 'anonymous'">
          <p class="eyebrow">WELCOME TO PULSEPASS</p>
          <h2>登录 PulsePass</h2>
          <p class="supporting-text">使用你的账号继续。</p>
          <form @submit.prevent="login">
            <div class="field">
              <label for="username">账号</label>
              <input
                id="username"
                v-model="username"
                name="username"
                autocomplete="username"
                maxlength="100"
                required
                :disabled="busy"
              />
            </div>
            <div class="field">
              <label for="password">密码</label>
              <input
                id="password"
                v-model="password"
                name="password"
                type="password"
                autocomplete="current-password"
                required
                :disabled="busy"
              />
            </div>
            <button type="submit" :disabled="busy">
              {{ busy ? '正在登录…' : '登录' }}
            </button>
          </form>
        </template>

        <template v-else-if="phase === 'authenticated' && user">
          <p class="eyebrow">YOUR PULSEPASS</p>
          <h2>欢迎回来</h2>
          <p class="supporting-text">已确认你的登录身份。</p>
          <dl class="identity">
            <div>
              <dt>账号</dt>
              <dd>{{ user.username }}</dd>
            </div>
            <div>
              <dt>身份</dt>
              <dd>{{ user.role === 'ADMIN' ? '管理员' : '普通用户' }}</dd>
            </div>
          </dl>
          <button :disabled="busy" @click="logout">
            {{ busy ? '正在退出…' : '退出登录' }}
          </button>
        </template>

        <template v-else>
          <h2>确认登录状态</h2>
          <p class="supporting-text">暂时无法确认你的登录状态。</p>
          <button :disabled="busy" @click="checkSession">重新检查</button>
        </template>

        <p v-if="error" role="alert" class="error-message">{{ error }}</p>
        <p v-if="notice" role="status" class="notice-message">{{ notice }}</p>
      </section>
    </main>
    <TicketingPanel
      v-if="phase === 'anonymous' || phase === 'authenticated'"
      :key="user?.id ?? 'visitor'"
      :user="user"
      @expired="checkSession"
    />
    <AdminPanel
      v-if="phase === 'authenticated' && user?.role === 'ADMIN'"
      :key="user.id"
      @expired="checkSession"
    />
    <MonitoringPanel
      v-if="phase === 'authenticated' && user?.role === 'ADMIN'"
      :key="user.id"
      @expired="checkSession"
    />
    <AgentPanel
      v-if="phase === 'authenticated' && user?.role === 'ADMIN'"
      :key="user.id"
      @expired="checkSession"
    />
    <footer>让期待，成为现场。</footer>
  </div>
</template>

<style>
:root {
  font-family: 'Segoe UI', 'Microsoft YaHei', sans-serif;
  color: #182235;
  background: #f5f5f1;
  font-synthesis: none;
}
* {
  box-sizing: border-box;
}
body {
  margin: 0;
  min-width: 320px;
}
button,
input {
  font: inherit;
}
button {
  width: 100%;
  padding: 13px 20px;
  border: 1px solid #303eaa;
  border-radius: 10px;
  color: white;
  background: #303eaa;
  cursor: pointer;
  font-weight: 600;
}
button:hover:not(:disabled) {
  background: #243185;
}
button:disabled {
  opacity: 0.65;
  cursor: wait;
}
button:focus-visible,
input:focus-visible {
  outline: 3px solid #9da8ef;
  outline-offset: 3px;
}
.page-shell {
  max-width: 1200px;
  margin: auto;
  padding: 40px 48px 28px;
}
.site-header {
  display: flex;
  align-items: center;
  gap: 12px;
}
.brand-mark {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  color: white;
  background: #303eaa;
  border-radius: 12px;
  font-size: 26px;
  font-weight: 700;
}
.site-header h1 {
  margin: 0;
  font-size: 21px;
  letter-spacing: -0.5px;
}
.site-header p {
  margin: 4px 0 0;
  color: #667085;
  font-size: 12px;
  letter-spacing: 2px;
}
.login-layout {
  display: grid;
  grid-template-columns: 1fr 400px;
  align-items: center;
  gap: 70px;
  min-height: 630px;
  padding: 60px 0;
}
.eyebrow {
  color: #4454b8;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 1.6px;
}
.login-layout.signed-in {
  min-height: auto;
  padding: 26px 0;
}
.signed-in .introduction h2 {
  font-size: 28px;
}
.introduction h2 {
  margin: 22px 0;
  font-size: clamp(32px, 3.6vw, 46px);
  line-height: 1.55;
  letter-spacing: -1.6px;
  font-weight: 650;
}
.intro-copy {
  color: #667085;
  font-size: 15px;
  line-height: 1.9;
}
.account-card {
  padding: 36px;
  border: 1px solid #e1e4e9;
  border-radius: 20px;
  background: white;
  box-shadow: 0 12px 40px #18223506;
}
.account-card h2 {
  margin: 14px 0 10px;
  font-size: 25px;
  letter-spacing: -0.6px;
}
.supporting-text {
  color: #667085;
  font-size: 14px;
  line-height: 1.8;
  margin-bottom: 28px;
}
.field {
  display: grid;
  gap: 9px;
  margin: 20px 0;
}
.field label {
  font-size: 14px;
  font-weight: 600;
}
.field input {
  width: 100%;
  min-height: 46px;
  border: 1px solid #cfd4de;
  border-radius: 9px;
  padding: 10px 12px;
  background: #fcfcfd;
  color: #182235;
}
.field input:disabled {
  opacity: 0.7;
}
form button {
  margin-top: 8px;
}
.identity {
  margin: 26px 0;
  padding: 18px;
  background: #f6f7fb;
  border-radius: 10px;
}
.identity div {
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr);
  gap: 12px;
  margin: 10px 0;
  font-size: 14px;
}
.identity dt {
  color: #667085;
}
.identity dd {
  margin: 0;
  overflow-wrap: anywhere;
}
.error-message,
.notice-message {
  padding: 12px;
  margin: 20px 0 0;
  border-radius: 9px;
  font-size: 13px;
  line-height: 1.8;
}
.error-message {
  background: #fff3f1;
  color: #a33026;
}
.notice-message {
  background: #edf6f0;
  color: #286447;
}
footer {
  border-top: 1px solid #e1e4e9;
  padding-top: 22px;
  color: #737d8f;
  font-size: 12px;
}
@media (max-width: 800px) {
  .page-shell {
    padding: 26px 22px;
  }
  .login-layout {
    grid-template-columns: minmax(0, 1fr);
    gap: 28px;
    padding: 38px 0;
    min-height: auto;
  }
  .introduction h2 {
    font-size: 30px;
    letter-spacing: -1px;
    margin: 12px 0;
  }
  .intro-copy {
    margin-bottom: 0;
    font-size: 14px;
  }
  .account-card {
    width: 100%;
    max-width: 440px;
    padding: 26px;
    margin: auto;
  }
}
</style>
