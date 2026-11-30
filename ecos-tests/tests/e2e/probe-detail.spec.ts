import { test, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/** 探针 2：在本体页点击「新建本体元素 → 新建对象类型」后，抓详情页 Tab 与映射面板 DOM。 */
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

test('probe object detail tabs', async ({ page }) => {
  test.slow();
  test.setTimeout(240000);
  fs.mkdirSync(OUT, { recursive: true });
  await login(page);
  await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(4000);
  // 新建对象→ 自动进入详情
  await page.getByRole('button', { name: /新建本体元素/ }).first().click();
  await page.waitForTimeout(800);
  await page.getByRole('button', { name: /^新建对象类型$/ }).first().click();
  await page.waitForTimeout(4000);
  await page.screenshot({ path: path.join(OUT, 'detail-after-create.png'), fullPage: true });

  const tabs = await page.locator('button').evaluateAll((els) =>
    els.map((e) => (e.textContent || '').trim().slice(0, 20)).filter((t) => t && t.length < 21),
  );
  fs.writeFileSync(path.join(OUT, 'detail-buttons.json'), JSON.stringify(tabs, null, 2), 'utf8');

  const sel = await page.locator('select').evaluateAll((els) =>
    els.map((e) => ({
      options: Array.from((e as HTMLSelectElement).options).map((o) => o.textContent).slice(0, 10),
      value: (e as HTMLSelectElement).value,
    })),
  );
  fs.writeFileSync(path.join(OUT, 'detail-selects.json'), JSON.stringify(sel, null, 2), 'utf8');
  console.log('TABS:', tabs.slice(0, 40).join(' | '));
  console.log('SELECTS:', JSON.stringify(sel));
});
