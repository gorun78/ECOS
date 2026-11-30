import { test, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/** 临时探针：抓本体页进入对象详情后的可点击元素与文案，用于写正式 I2 脚本。 */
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

test('probe ontology sidebar', async ({ page }) => {
  test.slow();
  test.setTimeout(180000);
  fs.mkdirSync(OUT, { recursive: true });
  await login(page);
  await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(4000);

  const buttons = await page.locator('button').evaluateAll((els) =>
    els.map((e) => ({ text: (e.textContent || '').trim().slice(0, 40), cls: (e.className || '').toString().slice(0, 60) })),
  );
  fs.writeFileSync(path.join(OUT, 'ontology-buttons.json'), JSON.stringify(buttons, null, 2), 'utf8');

  // 尝试点「对象」类目
  const objCat = page.getByRole('button', { name: /对象/ }).first();
  if (await objCat.count()) { await objCat.click(); await page.waitForTimeout(1500); }
  const after = await page.locator('button').evaluateAll((els) =>
    els.map((e) => ({ text: (e.textContent || '').trim().slice(0, 40) })).filter((x) => x.text),
  );
  fs.writeFileSync(path.join(OUT, 'ontology-buttons-after-cat.json'), JSON.stringify(after, null, 2), 'utf8');
  await page.screenshot({ path: path.join(OUT, 'ontology-probe.png'), fullPage: true });
});
