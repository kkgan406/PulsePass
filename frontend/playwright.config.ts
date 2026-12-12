import { defineConfig } from '@playwright/test';
import process from 'node:process';
import path from 'node:path';

const backend = process.env.E2E_BACKEND_URL;
const output = process.env.E2E_OUTPUT_DIR;
if (!backend || !output || !process.env.E2E_PASSWORD) {
  throw new Error(
    'Run browser tests through the browser-e2e Maven profile with an isolated database',
  );
}

export default defineConfig({
  testDir: './e2e',
  outputDir: path.join(output, 'artifacts'),
  workers: 1,
  retries: 0,
  timeout: 20000,
  expect: { timeout: 5000 },
  reporter: [
    ['list'],
    ['json', { outputFile: path.join(output, 'results.json') }],
  ],
  use: {
    browserName: 'chromium',
    baseURL: 'http://127.0.0.1:4173',
    viewport: { width: 1280, height: 800 },
    actionTimeout: 8000,
    trace: 'off',
    video: 'off',
    screenshot: 'off',
  },
  webServer: {
    command: 'npm run dev -- --port 4173 --strictPort',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: false,
    timeout: 30000,
    env: { API_PROXY_TARGET: backend },
  },
});
