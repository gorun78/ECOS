import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * DIKCW 界面演练 · 交互元素探针（2026-11-28）。
 * 只输出「可点击/可输入元素的文本清单」，供固化选择器用；不截图。
 * 跑法：PROBE=1 npx playwright test tests/e2e/dikcw-ui-probe.spec.ts --project=app
 */
const OUT = path.resolve(__dirname, '../../../docs/90-归档/演练-2026-11-28/interactive');

// 凭据只走 env（ECOS_USER/ECOS_PASS，见 helpers/ecos.creds），禁明文兜底——仓库规范 ecos-tests/AGENTS.md

async function login(page: Page) {
  await page.goto('/#/login', { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('input[type="password"]', { timeout: 20000 });
  await page.locator('input[type="text"]').first().fill(creds().username);
  await page.locator('input[type="password"]').first().fill(creds().password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(4000);
  if (page.url().includes('/login')) throw new Error('登录未成功: ' + page.url());
}

async function inventory(page: Page, name: string) {
  const data = await page.evaluate(() => {
    const vis = (el: Element) => {
      const r = (el as HTMLElement).getBoundingClientRect();
      const s = getComputedStyle(el as HTMLElement);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
    };
    const txt = (el: Element) => (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 60);
    const buttons = Array.from(document.querySelectorAll('button,[role="button"],a'))
      .filter(vis).map((e) => ({ tag: e.tagName, t: txt(e), title: e.getAttribute('title') || '', aria: e.getAttribute('aria-label') || '' }))
      .filter((b) => b.t || b.title || b.aria).slice(0, 200);
    const inputs = Array.from(document.querySelectorAll('input,textarea,select'))
      .filter(vis).map((e) => ({
        tag: e.tagName, type: e.getAttribute('type') || '', ph: e.getAttribute('placeholder') || '',
        name: e.getAttribute('name') || '', id: e.getAttribute('id') || '', aria: e.getAttribute('aria-label') || '',
        opts: e.tagName === 'SELECT' ? Array.from((e as HTMLSelectElement).options).map((o) => o.text).slice(0, 20) : undefined,
      })).slice(0, 100);
    const tableHeads = Array.from(document.querySelectorAll('th')).filter(vis).map(txt).slice(0, 40);
    const headings = Array.from(document.querySelectorAll('h1,h2,h3')).filter(vis).map(txt).slice(0, 30);
    const bodyText = (document.body.innerText || '').replace(/\s+/g, ' ').slice(0, 2500);
    return { buttons, inputs, tableHeads, headings, bodyText };
  });
  fs.mkdirSync(OUT, { recursive: true });
  fs.writeFileSync(path.join(OUT, `${name}.json`), JSON.stringify(data, null, 2), 'utf8');
}

test.describe('DIKCW 交互探针', () => {
  test.slow();
  test('probe interactive', async ({ page }) => {
    test.skip(process.env.PROBE !== '1', '探针专用');
    await login(page);
    const routes: Array<[string, string]> = [
      ['data-workbench', 'dw-home'],
      ['ontology_workbench', 'onto-home'],
      ['knowledge_view', 'kb-home'],
      ['workbench', 'wb-home'],
      ['workbench/scenario-engine', 'wb-engine'],
      ['workbench/scenario-engine?tab=cognitive-assets', 'wb-engine-cog'],
    ];
    for (const [r, n] of routes) {
      await page.goto(`/#/${r}`, { waitUntil: 'domcontentloaded' });
      await page.waitForTimeout(3000);
      await inventory(page, n);
    }
  });
});
