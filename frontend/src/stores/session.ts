import { defineStore } from 'pinia'
import { ref } from 'vue'
import * as auth from '../api/auth'
import { ApiError } from '../api/http'
import type { User } from '../api/types'
export const useSession = defineStore('session', () => {
  const user = ref<User | null>(null); const ready = ref(false)
  async function initialize() { try { user.value = await auth.me() } catch (e) { if (e instanceof ApiError && e.status === 401) user.value = null; else throw e } finally { ready.value = true } }
  async function signIn(username: string, password: string) { await auth.login(username, password); await initialize() }
  async function signOut() { await auth.logout(); user.value = null }
  return { user, ready, initialize, signIn, signOut }
})
