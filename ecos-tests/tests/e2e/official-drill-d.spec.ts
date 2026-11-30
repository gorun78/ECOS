import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * ECOS 正式演练（2026-11-30）· D→I→K→C→W→A/S 全程界面驱动
 *
 * 依据：docs/40-实现/ECOS-DIKCW全链路演练方案-2026-11-30.md
 * 纪律：每个动作都是真实界面点击/填写；证据 = 截图 + 页面回显 + 关键请求/响应 + 库内复核（外层脚本）。
 * 凭据只走 env（ECOS_USER/ECOS_PASS）。
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/50-测试/演练-2026-11-30');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');

const SCENARIO_NAME = '各部门年底业绩预测（正式演练）';
const SCENARIO_GOAL = '基于各部门合同额与待回款事实，预测 2026 年底业绩缺口并给出会议跟进优先级。';
const QUESTION = '各部门 2026 年底业绩（合同额与待回款）预测如何？应重点跟进哪些部门？';
const DEPTS: Array<[string, string, number, number]> = [
  ['sf-001', '政务服务产品线', 787374058.27, 175579859.83],
  ['sf-002', '政府软件服务部', 440350826.23, 56927018.33],
  ['sf-003', '金融科技事业部', 288881557.92, 24473179.33],
  ['sf-004', '招生考试业务线', 149295801.17, 30223905.13],
  ['sf-005', '经营管理业务线', 126151006.6, 27737236.0],
  ['sf-006', '财政业务线', 103120808.07, 19388249.13],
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
  await page.waitForSelector('input[type="password"]', { timeout: 25000 });
  await page.locator('input[type="text"]').first().fill(creds().username);
  await page.locator('input[type="password"]').first().fill(creds().password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(3500);
  const pwdGone = (await page.locator('input[type="password"]').count()) === 0;
  if (!pwdGone) throw new Error('登录未成功');
}
/** 页面全文（压缩空白），用于回显断言 */
async function bodyText(page: Page): Promise<string> {
  return (await page.locator('body').innerText()).replace(/\s+/g, ' ');
}

test.describe.serial('正式演练 · D 层（土）数据接入', () => {
  test.slow();
  test.setTimeout(10 * 60 * 1000);

  test('D1 连接测试（ENT2-PG）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3000);
    await page.getByText('ENT2-PG').first().click();
    await page.waitForTimeout(2500);
    const btn = page.getByRole('button', { name: /测试连接/ }).first();
    await expect(btn).toBeVisible({ timeout: 20000 });
    await btn.click();
    await page.waitForTimeout(7000);
    await shot(page, 'D1-01-test-connection');
    const t = await bodyText(page);
    record('D1', { ok: /连接测试成功|成功/.test(t), segment: t.slice(t.indexOf('ENT2-PG'), t.indexOf('ENT2-PG') + 600) });
  });

  test('D2 元数据采集（12 表 RAW 登记）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByText('ENT2-PG').first().click();
    await page.waitForTimeout(3000);
    const collect = page.getByRole('button', { name: /^立即采集$/ }).first();
    await expect(collect).toBeVisible({ timeout: 20000 });
    await collect.click();
    await page.waitForTimeout(4000);
    await shot(page, 'D2-01-collect-submitted');
    let done = false;
    for (let i = 0; i < 40; i++) {
      const b = await bodyText(page);
      if (/SUCCEEDED/.test(b)) { done = true; break; }
      await page.waitForTimeout(1500);
    }
    await shot(page, 'D2-02-collect-succeeded');
    record('D2', { done });
    expect(done).toBeTruthy();
  });

  test('D3 数据采集（核心 3 表入湖）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByText('ENT2-PG').first().click();
    await page.waitForTimeout(3000);
    // 切「数据采集」子 Tab
    await page.getByRole('button', { name: /^数据采集$/ }).first().click();
    await page.waitForTimeout(1500);
    // 全选（含 12 表；也可只选核心表，全选更符合会议全量口径）
    const selectAll = page.getByRole('button', { name: /^(全选|清空)$/ }).first();
    if (await selectAll.count()) {
      const label = (await selectAll.innerText()).trim();
      if (label.includes('全选')) await selectAll.click();
      await page.waitForTimeout(800);
    }
    const run = page.getByRole('button', { name: /^立即采集$/ }).last();
    await expect(run).toBeVisible({ timeout: 20000 });
    await run.click();
    await page.waitForTimeout(5000);
    await shot(page, 'D3-01-ingest-submitted');
    let ok = false;
    for (let i = 0; i < 60; i++) {
      const b = await bodyText(page);
      if (/SUCCEEDED/.test(b) && !/采集中\.\.\./.test(b)) { ok = true; break; }
      await page.waitForTimeout(2000);
    }
    await shot(page, 'D3-02-ingest-done');
    record('D3', { ok, tail: (await bodyText(page)).slice(-700) });
  });

  test('D4 业务事实登记（6 部门 CURATED 事实）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByRole('button', { name: '业务事实登记' }).first().click();
    await page.waitForTimeout(1500);
    await page.getByTestId('fw-layer').selectOption('CURATED');
    await shot(page, 'D4-01-factwrite-tab');
    const base = JSON.parse(await page.getByTestId('fw-rows').inputValue()) as Record<string, unknown>;
    const results: Array<Record<string, unknown>> = [];
    for (const [id, dept, contract, unreceived] of DEPTS) {
      const payload = {
        ...base,
        id,
        project_id: `dept-${id.slice(-3)}`,
        department_id: dept,
        contract_base: contract,
        amount: unreceived,
        period: '2026-12',
        source_ref: 'enterprise_src.project_info#lead_dept',
      };
      await page.getByTestId('fw-rows').fill(JSON.stringify(payload, null, 2));
      await page.getByRole('button', { name: '换新幂等键' }).first().click();
      await page.waitForTimeout(300);
      await page.getByRole('button', { name: /登记写入/ }).first().click();
      await page.waitForTimeout(3500);
      const t = await bodyText(page);
      results.push({ id, ok: /载体已声明 true/.test(t) || /declared.*true/i.test(t) });
      if (id === 'sf-001') await shot(page, 'D4-02-first-fact');
    }
    await shot(page, 'D4-03-all-facts');
    record('D4', { results });
    expect(results.filter((r) => r.ok).length).toBeGreaterThanOrEqual(5);
  });

  test('D5 同键重放（幂等）', async ({ page }) => {
    await login(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2500);
    await page.getByRole('button', { name: '业务事实登记' }).first().click();
    await page.waitForTimeout(1200);
    const base = JSON.parse(await page.getByTestId('fw-rows').inputValue()) as Record<string, unknown>;
    await page.getByTestId('fw-rows').fill(JSON.stringify({
      ...base, id: 'sf-007', project_id: 'dept-007', department_id: '幂等验证部门',
      contract_base: 1000, amount: 100,
    }, null, 2));
    await page.getByRole('button', { name: '换新幂等键' }).first().click();
    await page.waitForTimeout(300);
    await page.getByRole('button', { name: /登记写入/ }).first().click();
    await page.waitForTimeout(3500);
    await shot(page, 'D5-01-first');
    await page.getByRole('button', { name: /同键重放/ }).first().click();
    await page.waitForTimeout(3500);
    const t = await bodyText(page);
    await shot(page, 'D5-02-replay');
    record('D5', { replayHit: /库内未新增行/.test(t) });
    expect(t).toContain('库内未新增行');
  });
});
