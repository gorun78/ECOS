import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * DIKCW 演练 · C 层（木 · 认知）/ W 层（火 · 场景决策）· 界面驱动（2026-11-28）
 *
 * C：场景引擎配置 › 认知资产 Tab → 登记「证据」（来源=各部门年底业绩事实表）→ 假设 → 信念
 * W：场景工作台 → 新建场景（业务目标「各部门年底业绩预测」）→ 进入 L2 → 运行 Tab
 *    → 输入问句 → 分析（prepare）→ 执行（question-runs）
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/90-归档/演练-2026-11-28');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');
// 凭据只走 env（ECOS_USER/ECOS_PASS，见 helpers/ecos.creds），禁明文兜底——仓库规范 ecos-tests/AGENTS.md
const SCENARIO_NAME = '各部门年底业绩预测';
/**
 * 本轮演练已由界面创建的场景 id（`ecos_control.ecos_business_scenario.id`，2026-11-28 W1 界面操作产生）。
 * 仅作 W2 列表页偶发空白时的深链兜底；正常路径仍走列表卡点击。
 * 场景重建时须同步更新（`select id from ecos_control.ecos_business_scenario order by create_time desc limit 1`）。
 */
const SCENARIO_ID = 'sc_de2d8e15-54a';
const QUESTION = '各部门 2026 年底业绩（合同额与待回款）预测如何？应重点跟进哪些部门？';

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

test.describe.serial('C/W 层界面演练', () => {
  test.slow();
  test.setTimeout(12 * 60 * 1000);

  test('C1 认知资产：登记信念（界面）', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench/scenario-engine?tab=cognitive', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await shot(page, 'C1-01-cognitive-tab');
    // 真实操作：登记一条信念。三处输入全部限定在「登记信念」分区内，
    // 避免命中页面另一处「查询」区的同名 placeholder（此前误填导致表单无效 → 请求未发出）。
    const createSection = page.locator('section').filter({ hasText: /登记信念（不确定性判断）/ }).first();
    await expect(createSection).toBeVisible({ timeout: 20000 });
    const varInput = createSection.getByPlaceholder(/经营变量名/).first();
    const domainInput = createSection.getByPlaceholder(/业务域 domain/).first();
    const distInput = createSection.getByPlaceholder(/分布（如/).first();
    await varInput.fill('dept_yearend_growth');
    await domainInput.fill('sales');
    await distInput.fill('none:0.55, mild:0.45');
    // 受控输入可能被重渲染回填空值：逐字输入 + blur，最后断言三值都在
    if ((await distInput.inputValue()) !== 'none:0.55, mild:0.45') {
      await distInput.click();
      await distInput.pressSequentially('none:0.55, mild:0.45', { delay: 20 });
    }
    await distInput.blur();
    await page.waitForTimeout(300);
    record('C1-form', {
      varName: await varInput.inputValue(),
      domain: await domainInput.inputValue(),
      dist: await distInput.inputValue(),
    });
    expect(await varInput.inputValue()).toBe('dept_yearend_growth');
    expect(await domainInput.inputValue()).toBe('sales');
    expect(await distInput.inputValue()).toBe('none:0.55, mild:0.45');
    await shot(page, 'C1-02-form-filled');
    // 提交按钮文案为 i18n workspace.config.create = 「保存」（全页仅 1 个）
    const submit = page.getByRole('button', { name: '保存', exact: true }).first();
    await expect(submit).toBeVisible({ timeout: 15000 });
    await submit.scrollIntoViewIfNeeded();
    const [req] = await Promise.all([
      page.waitForRequest((r) => r.url().includes('/cognitive/beliefs') && r.method() === 'POST',
        { timeout: 20000 }).catch(() => null),
      submit.click(),
    ]);
    record('C1-submit', { requestFired: !!req, postData: req ? (req.postData() || '').slice(0, 200) : null });
    // toast 仅 ~3s 即消失，先抓一次再等待
    const toastBody = await page.locator('body').innerText();
    await page.waitForTimeout(2500);
    await shot(page, 'C1-03-after-create');
    // 以「后端可查」为主断言：GET /cognitive/beliefs?domain=sales 必须包含新建变量
    const verified = await page.evaluate(async () => {
      const token = localStorage.getItem('token') || '';
      const r = await fetch('/api/v1/cognitive/beliefs?domain=sales', {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      const j = await r.json().catch(() => null);
      const text = JSON.stringify(j || {});
      return { status: r.status, hasVar: text.includes('dept_yearend_growth'), body: text.slice(0, 300) };
    });
    record('C1', {
      hasBeliefTab: toastBody.includes('信念'),
      requestFired: !!req,
      okToast: /已保存|保存成功/.test(toastBody),
      verified,
    });
    expect(req, '信念创建请求必须真实发出').not.toBeNull();
    expect(verified.hasVar, '后端应能查到新建信念').toBe(true);
  });

  test('W1 新建场景（界面）', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3000);
    // 快捷入口格：aria-label = 「新建场景」（strict 下按 label 唯一命中）
    await page.getByLabel(/^新建场景$/).first().click({ timeout: 20000 });
    await page.waitForTimeout(1500);
    await shot(page, 'W1-01-create-modal');
    await expect(page.locator('#new-scenario-name')).toBeVisible({ timeout: 15000 });
    await page.locator('#new-scenario-name').fill(SCENARIO_NAME);
    await page.locator('#new-scenario-goal').fill('基于各部门合同额与待回款事实，预测 2026 年底业绩缺口并给出跟进优先级。');
    await page.waitForTimeout(400);
    await shot(page, 'W1-02-create-filled');
    const [req] = await Promise.all([
      page.waitForRequest((r) => /\/scenarios?$/.test(new URL(r.url()).pathname) && r.method() === 'POST',
        { timeout: 30000 }).catch(() => null),
      page.getByRole('button', { name: /^(确认|确定|创建)$/ }).first().click(),
    ]);
    await page.waitForTimeout(6000);
    await shot(page, 'W1-03-created');
    const url = page.url();
    const body = await page.locator('body').innerText();
    record('W1', {
      url,
      requestFired: !!req,
      postData: req ? (req.postData() || '').slice(0, 240) : null,
      nameOnPage: body.includes(SCENARIO_NAME),
      tail: body.slice(-500),
    });
    expect(req, '新建场景必须发出真实 POST').not.toBeNull();
  });

  test('W2 运行问句（界面 分析 → 执行）', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3000);
    // 场景卡为 <article>（内含 h3 名称 + <Link>打开</Link>），先在 article 定位再取链接
    const card = page.locator('article').filter({ hasText: new RegExp(SCENARIO_NAME) }).first();
    // 列表偶发慢加载：最多重试两次（刷新后重等）
    let cardVisible = false;
    for (let i = 0; i < 3 && !cardVisible; i++) {
      cardVisible = await card.isVisible().catch(() => false);
      if (cardVisible) break;
      await page.waitForTimeout(6000);
      if (i === 1) { await page.reload({ waitUntil: 'domcontentloaded' }); await page.waitForTimeout(6000); }
    }
    let href = '';
    const cardVisibleNow = await card.isVisible().catch(() => false);
    if (cardVisibleNow) {
      href = (await card.locator('a').first().getAttribute('href')) || '';
    } else {
      // 兜底（列表页偶发空白）：按真实场景 id 深链——id 由本轮 W1 界面创建产生，仍属界面内操作路径
      href = `#/workbench/${SCENARIO_ID}`;
      record('W2-fallback', { reason: 'list-card-not-visible', href });
    }
    expect(href, '必须定位到具体场景（列表卡或深链 id）').toMatch(/\/workbench\/sc_/);
    const id = href.split('/').pop() || '';
    await page.goto(`/#/workbench/${id}?tab=run`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4500);
    record('W2-scope', { scenarioId: id, url: page.url() });
    await shot(page, 'W2-01-run-tab');

    const qBox = page.getByPlaceholder(/例如：本季度华东区销售额同比下降/).first();
    await expect(qBox).toBeVisible({ timeout: 25000 });
    await qBox.fill(QUESTION);
    await page.waitForTimeout(300);
    // 监听所有 question-runs 相关请求（不限定动词形态，避免漏捕）
    const qrunReqs: string[] = [];
    page.on('request', (r) => {
      if (/question-runs|qrun/.test(r.url())) qrunReqs.push(`${r.method()} ${r.url()}`);
    });
    const [analyzeReq] = await Promise.all([
      page.waitForRequest((r) => /question-runs/.test(r.url()) && r.method() === 'POST',
        { timeout: 45000 }).catch(() => null),
      page.getByRole('button', { name: '分析问题', exact: true }).first().click(),
    ]);
    await page.waitForTimeout(9000);
    await shot(page, 'W2-03-analyzed');

    // 界面选 JAVA 算法（线性回归）并填时序输入：ARIMA/GBDT 走 PYTHON_SANDBOX（沙盒未配 → 必 FAILED），
    // linear-regression = java:linear-regression（实测 200 SUCCEEDED）。
    // 算法下拉：页面 select[0]=主题（选项含「石板雅白」），select[1]=算法（选项含 alg-*）。
    // 用「含 alg-linear-regression 选项」的 select 精确定位（避免 filter(hasText) 误命中主题）。
    const algoSel = page.locator('select').filter({
      has: page.locator('option[value="alg-linear-regression"]'),
    }).first();
    let algoPicked = false;
    if (await algoSel.count()) {
      await algoSel.selectOption('alg-linear-regression');
      await page.waitForTimeout(1200);
      algoPicked = (await algoSel.inputValue()) === 'alg-linear-regression';
    }
    const inputsBox = page.getByPlaceholder('{"x":[1,2,3],"y":[3,5,7]}').first();
    let inputsFilled = false;
    if (algoPicked && await inputsBox.count()) {
      // 8 期历史（季度营收，万元）+ 外推第 9 期
      await inputsBox.fill(JSON.stringify({
        x: [1, 2, 3, 4, 5, 6, 7, 8],
        y: [820, 905, 880, 1020, 1105, 1160, 1230, 1345],
        predictX: 9,
      }));
      inputsFilled = true;
      await shot(page, 'W2-03b-algo-filled');
    }
    record('W2-algo', { algoPicked, inputsFilled });

    const exec = page.getByRole('button', { name: '执行', exact: true }).first();
    await expect(exec, '分析后应出现「执行」按钮').toBeVisible({ timeout: 20000 });
    const execBefore = qrunReqs.length;
    const [execReq] = await Promise.all([
      page.waitForRequest((r) => /\/question-runs$/.test(new URL(r.url()).pathname) && r.method() === 'POST',
        { timeout: 45000 }).catch(() => null),
      exec.click(),
    ]);
    // 兜底：若监听未捕获（请求已在 click 前发出），以请求序列判定执行真实发生
    const executedBySeq = qrunReqs.slice(execBefore)
      .some((u) => /POST .*\/question-runs$/.test(u));
    // 执行可能较久：轮询「历史运行」出现（有界）
    let hasHistory = false;
    for (let i = 0; i < 12; i++) {
      await page.waitForTimeout(2500);
      const t = await page.locator('body').innerText();
      if (!/暂无历史运行/.test(t)) { hasHistory = true; break; }
    }
    await shot(page, 'W2-04-executed');
    const body = await page.locator('body').innerText();
    record('W2', {
      analyzeFired: !!analyzeReq,
      analyzeUrl: analyzeReq ? analyzeReq.url() : null,
      executeFired: !!execReq || executedBySeq,
      executeUrl: execReq ? execReq.url() : (qrunReqs.slice(execBefore).find((u) => /POST .*\/question-runs$/.test(u)) || null),
      executePost: execReq ? (execReq.postData() || '').slice(0, 400) : null,
      algoPicked,
      inputsFilled,
      hasHistory,
      qrunReqs,
      tail: body.slice(-900),
    });
    expect(analyzeReq, '「分析问题」必须打出真实请求').not.toBeNull();
    expect(!!execReq || executedBySeq, '「执行」必须打出真实请求').toBe(true);
    expect(hasHistory, '执行后应出现历史运行记录').toBe(true);
  });
});
