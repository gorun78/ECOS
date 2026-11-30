import { test, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

const OUT = path.resolve(__dirname, '../../../docs/90-归档/演练-2026-11-28/dom-probe');
// 凭据只走 env（ECOS_USER/ECOS_PASS，见 helpers/ecos.creds），禁明文兜底——仓库规范 ecos-tests/AGENTS.md

async function login(page: Page) {
  await page.goto('/#/login', { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('input[type="password"]', { timeout: 20000 });
  await page.locator('input[type="text"]').first().fill(creds().username);
  await page.locator('input[type="password"]').first().fill(creds().password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(3500);
}

test('probe dw datasets in page ctx', async ({ page }) => {
  test.slow();
  test.setTimeout(180000);
  fs.mkdirSync(OUT, { recursive: true });
  await login(page);
  await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(5000);

  // 在页面上下文里直接调 fetchDwDatasets 的底层 URL（与前端同源、同 token）
  const raw = await page.evaluate(async () => {
    const token = (window as any).localStorage.getItem('ecos_token')
      || (window as any).localStorage.getItem('token')
      || (window as any).localStorage.getItem('access_token') || '';
    const ls: Record<string, string> = {};
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i)!;
      ls[k] = String(localStorage.getItem(k)).slice(0, 40);
    }
    const res = await fetch('/api/v1/engine/data/layers/CURATED', {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    const text = await res.text();
    return { status: res.status, body: text.slice(0, 400), lsKeys: Object.keys(ls) };
  });
  fs.writeFileSync(path.join(OUT, 'dw-curated-probe.json'), JSON.stringify(raw, null, 2), 'utf8');
  console.log('PROBE:', JSON.stringify(raw).slice(0, 700));
});
