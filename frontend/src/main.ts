import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Activities from './pages/Activities.vue'
import Detail from './pages/Detail.vue'
import Login from './pages/Login.vue'
import Orders from './pages/Orders.vue'
import Notice from './pages/Notice.vue'
import { useSession } from './stores/session'
import './style.css'
const pinia = createPinia()
const router = createRouter({ history: createWebHistory(), routes: [
  { path: '/', component: Activities }, { path: '/activities/:id', component: Detail },
  { path: '/login', component: Login }, { path: '/orders', component: Orders, meta: { auth: true } },
  { path: '/forbidden', component: Notice, props: { title: '无法访问此页面', text: '当前账号没有访问权限。' } },
  { path: '/:pathMatch(.*)*', component: Notice, props: { title: '页面没有找到', text: '这个地址可能已改变，回到活动列表继续探索。' } },
] })
router.beforeEach(async to => { const session = useSession(pinia); if (!session.ready) { try { await session.initialize() } catch { /* page can still show public activities */ } } if (to.meta.auth && !session.user) return { path: '/login', query: { next: to.fullPath } } })
createApp(App).use(pinia).use(router).mount('#app')
