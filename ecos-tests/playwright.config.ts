import { defineConfig, devices } from '@playwright/test';
import fs from 'node:fs';
import path from 'node:path';

// 无第三方 dotenv：仅解析 ecos-tests/.env（KEY=VALUE，# 注释），已存在的环境变量优先
function loadDotEnv(): void {
  const file = path.resolve(__dirname, '.env');
  if (!fs.existsSync(file)) return;
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const eq = trimmed.indexOf('=');
    if (eq === -1) continue;
    const key = trimmed.slice(0, eq).trim();
    const value = trimmed.slice(eq + 1).trim().replace(/^["']|["']$/g, '');
    if (process.env[key] === undefined) process.env[key] = value;
  }
}
loadDotEnv();

// 默认用回环 IPv4：本机 localhost 解析为 ::1 时网关（监听 0.0.0.0）会 ECONNREFUSED，
// 而 java 侧 CLI 默认解析 IPv4 —— 两侧口径必须一致，否则同一用例一半过一半红。
export const ECOS_API = process.env.ECOS_API ?? 'http://127.0.0.1:8080';
export const ECOS_BASE = process.env.ECOS_BASE ?? 'http://localhost:3000';

export default defineConfig({
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  workers: 1,
  reporter: [['list'], ['json', { outputFile: 'results.json' }], ['html', { outputFolder: 'playwright-report', open: 'never' }]],
  outputDir: 'test-results',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  use: { trace: 'retain-on-failure', screenshot: 'only-on-failure' },
  globalSetup: './tests/global-setup.ts',
  projects: [
    {
      name: 'api',
      testDir: './tests/api',
      use: { baseURL: ECOS_API },
    },
    {
      name: 'app',
      testDir: './tests/e2e',
      use: { ...devices['Desktop Chrome'], baseURL: ECOS_BASE, viewport: { width: 1600, height: 1000 } },
    },
    {
      // T-5.4（2026-12-01）：CI 冒烟子集（--project=smoke 或 npm run test:smoke）
      name: 'smoke',
      testDir: './tests/smoke',
      use: { baseURL: ECOS_API },
    },
    {
      // design-05 F05-01~07/B.9-7 冻结验收用例（tests/scenario-cognition.spec.ts）：
      // API 面走 request 直连 gateway :8080；UI 面 page.goto 绝对地址 :3000（离线时 skip）。
      name: 'scenario-cognition',
      testDir: './tests',
      testMatch: /scenario-cognition\.spec\.ts$/,
      use: { ...devices['Desktop Chrome'], baseURL: ECOS_API, viewport: { width: 1600, height: 1000 } },
    },
  ],
});
