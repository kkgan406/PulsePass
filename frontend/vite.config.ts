import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
export default defineConfig(({ mode }) => {
  const target = loadEnv(mode, '.', '').PULSEPASS_PROXY_TARGET || 'http://127.0.0.1:8080'
  if (!/^http:\/\/127\.0\.0\.1:[0-9]{1,5}$/.test(target)) throw new Error('Proxy target must be a local HTTP address')
  return { plugins: [vue()], server: { host: '127.0.0.1', proxy: { '/api': target } } }
})
