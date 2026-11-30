import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * DIKCW 全链路演练 · D 层（土）· 全界面驱动（2026-11-28）
 *
 * 只做三件界面动作：
 *   D1 数据工作台 → DemoPG/ENT2-PG 连接列表与测试连接
 *   D2 元数据采集（ENT2-PG）：12 表登记 RAW + 字段元数据
 *   D3 业务事实登记 Tab（新增界面）：6 个部门年底业绩事实经写通道落 ecos_dw
 *   D4 同键重放（界面按钮）验幂等
 * 每步截图 + 界面回显落 ui-evidence.jsonl；库内实证由外层 psql 复核。
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/90-归档/演练-2026-11-28');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');
// 凭据只走 env（ECOS_USER/ECOS_PASS，见 helpers/ecos.creds），禁明文兜底——仓库规范 ecos-tests/AGENTS.md

const DEPTS: Array<[string, string, number, number]> = [
  ['sfc-001', '政务服务产品线', 787374058.27, 175579859.83],
  ['sfc-002', '政府软件服务部', 440350826.23, 56927018.33],
  ['sfc-003', '金融科技事业部', 288881557.92, 24473179.33],
  ['sfc-004', '招生考试业务线', 149295801.17, 30223905.13],
  ['sfc-005', '经营管理业务线', 126151006.6, 27737236.0],
  ['sfc-006', '财政业务线', 103120808.07, 19388249.13],
];

function record(step: string, data: Record<string, unknown>) {
  fs.mkdirSync(OUT_DIR, { recursive: true });
  fs.appendFileSync(EVIDENCE, JSON.stringify({ ts: new Date().toISOString(), step, ...data }) + '\n', 'utf8');
}
async function shot(page: Page, name: string) {
  fs.mkdirSync(SHOT_DIR, { recursive: true });
  await page.screenshot({ path: path.join(SHOT_DIR, `${name}.png`), fullPage: true });
}
async function login(page: Page) {
  await page.goto('/#/login', { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('input[type="password"]', { timeout: 20000 });
  await page.locator('input[type="text"]').first().fill(creds().username);
  await page.locator('input[type="password"]').first().fill(creds().password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(3500);
  const pwdGone = await page.locator('input[type="password"]').count() === 0;
  const sidebar = await page.getByText('企业认知操作系统').count() > 0;
  if (!pwdGone && !sidebar) throw new Error('登录未成功');
}

test.describe.serial('D 层 · 土（数据接入）', () => {
  test.slow();
  test.setTimeout(8 * 60 * 1000);

  test('D1 数据源连接与测试（界面）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByText('ENT2-PG').first().click();
    await page.waitForTimeout(2500);
    const testBtn = page.getByRole('button', { name: /测试连接/ }).first();
    await expect(testBtn).toBeVisible({ timeout: 15000 });
    await testBtn.click();
    await page.waitForTimeout(7000);
    await shot(page, 'D1-01-test-connection');
    const body = await page.locator('body').innerText();
    const seg = body.slice(body.indexOf('ENT2-PG'), body.indexOf('ENT2-PG') + 1200);
    record('D1', { segment: seg });
    expect(seg).toContain('ENT2-PG');
  });

  test('D2 元数据采集 ENT2-PG（界面「立即采集」）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByText('ENT2-PG').first().click();
    await page.waitForTimeout(3000);
    const metaTab = page.getByRole('button', { name: '元数据采集', exact: true });
    if (await metaTab.count()) { await metaTab.first().click(); await page.waitForTimeout(600); }
    const collectBtn = page.getByRole('button', { name: /^立即采集$/ }).first();
    await expect(collectBtn).toBeVisible({ timeout: 15000 });
    await collectBtn.click();
    await page.waitForTimeout(4000);
    await shot(page, 'D2-01-collect-submitted');
    let done = false;
    for (let i = 0; i < 40; i++) {
      const b = await page.locator('body').innerText();
      if (/SUCCEEDED/.test(b)) { done = true; break; }
      await page.waitForTimeout(1500);
    }
    await page.waitForTimeout(1500);
    await shot(page, 'D2-02-collect-succeeded');
    const b = await page.locator('body').innerText();
    record('D2', { done, hasPanel: b.includes('元数据采集实时进度') });
    expect(done).toBeTruthy();
  });

  test('D3 业务事实登记（写通道界面）6 部门', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2000);
    await page.getByRole('button', { name: '业务事实登记' }).first().click();
    await page.waitForTimeout(1500);
    // K 层抽取只读 layer=CURATED（KbEntityInstanceExtractionService DW_LAYER），故事实落 CURATED
    await page.getByTestId('fw-layer').selectOption('CURATED');
    expect(await page.getByTestId('fw-layer').inputValue()).toBe('CURATED');
    await page.waitForTimeout(300);
    await shot(page, 'D3-01-factwrite-tab');

    const rowText = await page.getByTestId('fw-rows').inputValue();
    const base = JSON.parse(rowText) as Record<string, unknown>;
    const results: Array<Record<string, unknown>> = [];

    for (const [id, dept, contract, unreceived] of DEPTS) {
      const payload = {
        ...base,
        id,
        project_id: `dept-${id.slice(-3)}`,
        department_id: dept,
        contract_base: contract,
        amount: unreceived,
      };
      await page.getByTestId('fw-rows').fill(JSON.stringify(payload, null, 2));
      // 每次换新幂等键（幂等验证单独在 D4）
      await page.getByRole('button', { name: '换新幂等键' }).first().click();
      await page.waitForTimeout(300);
      await page.getByRole('button', { name: /登记写入/ }).first().click();
      await page.waitForTimeout(3500);
      const bodyText = await page.locator('body').innerText();
      results.push({ dept, ok: bodyText.includes('载体已声明') && bodyText.includes('true') });
      if (id === 'sfc-001') await shot(page, 'D3-02-factwrite-first');
    }
    await page.waitForTimeout(1000);
    await shot(page, 'D3-03-factwrite-all');
    record('D3', { results });
    expect(results.every((r) => r.ok)).toBeTruthy();
  });

  test('D4 同键重放验幂等（界面按钮）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2000);
    await page.getByRole('button', { name: '业务事实登记' }).first().click();
    await page.waitForTimeout(1200);

    const base = JSON.parse(await page.getByTestId('fw-rows').inputValue()) as Record<string, unknown>;
    await page.getByTestId('fw-rows').fill(
      JSON.stringify({ ...base, id: 'sfc-007', project_id: 'dept-007', department_id: '幂等验证部门', contract_base: 1000, amount: 100 }, null, 2),
    );
    await page.getByRole('button', { name: '换新幂等键' }).first().click();
    await page.waitForTimeout(300);
    await page.getByRole('button', { name: /登记写入/ }).first().click();
    await page.waitForTimeout(3500);
    const first = await page.locator('body').innerText();
    await shot(page, 'D4-01-first-write');

    await page.getByRole('button', { name: /同键重放/ }).first().click();
    await page.waitForTimeout(3500);
    const second = await page.locator('body').innerText();
    await shot(page, 'D4-02-replay-write');

    record('D4', {
      firstHasReplayTrue: /幂等重放命中\s*true/.test(first),
      secondHasReplayTrue: /幂等重放命中\s*true/.test(second),
      secondHasReplayHint: second.includes('库内未新增行'),
    });
    expect(second).toContain('库内未新增行');
  });
});
