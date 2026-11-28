import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import Activities from './pages/Activities.vue'
import Detail from './pages/Detail.vue'
import Login from './pages/Login.vue'
import Orders from './pages/Orders.vue'
import Notice from './pages/Notice.vue'
import AdminLayout from './pages/admin/AdminLayout.vue'
import Dashboard from './pages/admin/Dashboard.vue'
import Agent from './pages/admin/Agent.vue'
import { useSession } from './stores/session'
import { access, useAdmin } from './stores/admin'
import './style.css'
import './admin.css'
const pinia = createPinia()
const router = createRouter({ history: createWebHistory(), routes: [
  { path: '/', component: Activities }, { path: '/activities/:id', component: Detail },
  { path: '/login', component: Login }, { path: '/orders', component: Orders, meta: { auth: true } },
  { path: '/forbidden', component: Notice, props: { title: '无法访问此页面', text: '当前账号没有访问权限。' } },
  { path: '/admin', component: AdminLayout, meta: { admin: true }, children: [
    { path: '', redirect: '/admin/dashboard' }, { path: 'dashboard', component: Dashboard }, { path: 'agent', component: Agent },
  ] },
  { path: '/:pathMatch(.*)*', component: Notice, props: { title: '页面没有找到', text: '这个地址可能已改变，回到活动列表继续探索。' } },
] })
router.beforeEach(async to => { const session = useSession(pinia); if (!session.ready || to.matched.some(r=>r.meta.admin)) { try { await session.initialize() } catch { if(to.matched.some(r=>r.meta.admin)){useAdmin(pinia).clear();return '/forbidden'} } } if (to.matched.some(r=>r.meta.admin)) { const a=access(session.user); if(a==='login')return { path:'/login',query:{next:to.fullPath} };if(a==='forbidden')return '/forbidden' } if (to.meta.auth && !session.user) return { path: '/login', query: { next: to.fullPath } } })
createApp(App).use(pinia).use(router).mount('#app')
