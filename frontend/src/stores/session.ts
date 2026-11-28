import { defineStore } from 'pinia'
import { ref } from 'vue'
import * as auth from '../api/auth'
import { ApiError } from '../api/http'
import type { User } from '../api/types'
export const useSession = defineStore('session', () => {
  const user = ref<User | null>(null); const ready = ref(false); const generation=ref(0)
  async function initialize() { const start=generation.value; try { const current=await auth.me(); if(start!==generation.value)return; if(user.value?.userId!==current.userId || user.value?.role!==current.role)generation.value++;user.value=current } catch (e) { if(start!==generation.value)return; if (e instanceof ApiError && e.status === 401) { generation.value++;user.value = null } else throw e } finally { ready.value = true } }
  async function signIn(username: string, password: string) { generation.value++;user.value=null;await auth.login(username, password); await initialize() }
  async function signOut() { generation.value++;user.value=null;await auth.logout() }
  return { user, ready, generation, initialize, signIn, signOut }
})
