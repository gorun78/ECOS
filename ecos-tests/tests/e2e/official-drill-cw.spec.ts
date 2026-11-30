import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * 正式演练（2026-11-30）· C 层（木）认知 / W 层（火）场景决策 / A·S 横切
 * C：认知资产（证据→假设→信念）
 * W：新建场景 → 定义页四类绑定并发布 → 场景运行（问句 分析→执行 → 历史运行对比）
 *    → 预测 run（L3 预测页/WhatIf）→ 决策页行动表单 → Copilot 真 LLM
 * A/S：经营看板 / 运营看板 / 数据质量 / 监控 / 任务中心 / 系统配置 / 知识监管
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/50-测试/演练-2026-11-30');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');
const SCENARIO_NAME = '各部门年底业绩预测（正式演练）';
const SCENARIO_GOAL = '基于各部门合同额与待回款事实，预测 2026 年底业绩缺口并给出会议跟进优先级。';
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
  await page.waitForSelector('input[type="password"]', { timeout: 25000 });
  await page.locator('input[type="text"]').first().fill(creds().username);
  await page.locator('input[type="password"]').first().fill(creds().password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForTimeout(3500);
  if ((await page.locator('input[type="password"]').count()) !== 0) throw new Error('登录未成功');
}
const bodyText = async (page: Page) => (await page.locator('body').innerText()).replace(/\s+/g, ' ');

test.describe.serial('正式演练 · C 层（木）认知资产', () => {
  test.slow();
  test.setTimeout(8 * 60 * 1000);

  test('C1 登记证据（指向 D 层事实）', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench/scenario-engine?tab=cognitive', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await page.getByRole('button', { name: /^证据$/ }).first().click();
    await page.waitForTimeout(1200);
    const section = page.locator('section').filter({ hasText: /登记证据/ }).first();
    await expect(section).toBeVisible({ timeout: 20000 });
    // 表单顺序（CognitiveAssetsPanel EvidenceSection）：来源类型 select → sourceRef input → confidence input → blob textarea
    await section.locator('select').first().selectOption('SYSTEM_DATA');
    await section.getByPlaceholder('来源定位（管道ID/URL/录入ID）').fill('ecos_dw.ecos_biz_stage_fact#sf-001');
    await section.getByPlaceholder('可信度 0~1（可选）').fill('0.86');
    await section.getByPlaceholder('结构化事实载荷（JSON 对象）').fill(JSON.stringify({
      fact: 'ecos_dw.ecos_biz_stage_fact#sf-001',
      department: '政务服务产品线',
      contract_base: 787374058.27,
      amount: 175579859.83,
      risk: 'HIGH',
    }));
    await shot(page, 'C1-01-evidence-form');
    const create = section.getByRole('button', { name: /保存|创建|登记/ }).first();
    // 2026-11-30：断言改为「网络响应 code=0」——页面 toast 不落 DOM 时文本断言会假绿
    const [resp] = await Promise.all([
      page.waitForResponse((r) => r.url().includes('/cognitive/evidence') && r.request().method() === 'POST', { timeout: 40000 }).catch(() => null),
      create.click(),
    ]);
    const body = resp ? await resp.text() : '';
    await page.waitForTimeout(2500);
    await shot(page, 'C1-02-evidence-created');
    record('C1', { httpStatus: resp ? resp.status() : null, respBody: body.slice(0, 300), tail: (await bodyText(page)).slice(-400) });
    expect(resp, '应发出 POST /cognitive/evidence').toBeTruthy();
    expect(JSON.parse(body).code, '后端应返回 code=0').toBe(0);
  });

  test('C2 登记假设（关联证据）', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench/scenario-engine?tab=cognitive', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await page.getByRole('button', { name: /^假设$/ }).first().click();
    await page.waitForTimeout(1200);
    const section = page.locator('section').filter({ hasText: /登记假设/ }).first();
    await expect(section).toBeVisible({ timeout: 20000 });
    // 假设表单：statement(全宽) / domain / metricRef / evidenceCsv(全宽)
    await section.getByPlaceholder('假设陈述').fill('政务服务产品线年底回款缺口将扩大，影响集团年度回款目标');
    await section.getByPlaceholder('业务域 domain（如 pricing）').fill('finance');
    await section.getByPlaceholder('关联经营变量（可选）').fill('dept_collection_gap');
    const create = section.getByRole('button', { name: /保存|创建|登记/ }).first();
    const [resp] = await Promise.all([
      page.waitForResponse((r) => r.url().includes('/cognitive/hypotheses') && r.request().method() === 'POST', { timeout: 40000 }).catch(() => null),
      create.click(),
    ]);
    const body = resp ? await resp.text() : '';
    await page.waitForTimeout(2500);
    await shot(page, 'C2-01-hypothesis');
    record('C2', { httpStatus: resp ? resp.status() : null, respBody: body.slice(0, 300), tail: (await bodyText(page)).slice(-400) });
    expect(resp, '应发出 POST /cognitive/hypotheses').toBeTruthy();
    expect(JSON.parse(body).code, '后端应返回 code=0').toBe(0);
  });

  test('C3 登记信念', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench/scenario-engine?tab=cognitive', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await page.getByRole('button', { name: /^信念$/ }).first().click();
    await page.waitForTimeout(1200);
    const section = page.locator('section').filter({ hasText: /登记信念/ }).first();
    await expect(section).toBeVisible({ timeout: 20000 });
    const varInput = section.getByPlaceholder(/经营变量名/).first();
    const domainInput = section.getByPlaceholder(/业务域 domain/).first();
    const distInput = section.getByPlaceholder(/分布（如/).first();
    await varInput.fill('dept_yearend_collection');
    await domainInput.fill('finance');
    await distInput.fill('on_track:0.55, shortfall:0.45');
    await distInput.blur();
    await page.waitForTimeout(300);
    const create = section.getByRole('button', { name: /保存|创建|登记/ }).first();
    const [resp] = await Promise.all([
      page.waitForResponse((r) => r.url().includes('/cognitive/beliefs') && r.request().method() === 'POST', { timeout: 40000 }).catch(() => null),
      create.click(),
    ]);
    const body = resp ? await resp.text() : '';
    await page.waitForTimeout(2500);
    await shot(page, 'C3-01-belief');
    record('C3', { httpStatus: resp ? resp.status() : null, respBody: body.slice(0, 300), tail: (await bodyText(page)).slice(-400) });
    expect(resp, '应发出 POST /cognitive/beliefs').toBeTruthy();
    expect(JSON.parse(body).code, '后端应返回 code=0').toBe(0);
  });
});

test.describe.serial('正式演练 · W 层（火）场景决策', () => {
  test.slow();
  test.setTimeout(15 * 60 * 1000);

  test('W1 新建场景', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3000);
    // L1 快捷入口是 aria-label 的 Link（workspace.l1.entry.new_scenario = 新建场景）
    await page.getByLabel('新建场景').first().click({ timeout: 20000 });
    await page.waitForTimeout(1500);
    await expect(page.locator('#new-scenario-name')).toBeVisible({ timeout: 15000 });
    await page.locator('#new-scenario-name').fill(SCENARIO_NAME);
    await page.locator('#new-scenario-goal').fill(SCENARIO_GOAL);
    await shot(page, 'W1-01-create-filled');
    const [resp] = await Promise.all([
      page.waitForResponse((r) => /\/scenarios?$/.test(new URL(r.url()).pathname) && r.request().method() === 'POST', { timeout: 30000 }).catch(() => null),
      page.getByRole('button', { name: /^(确认|确定|创建)$/ }).first().click(),
    ]);
    await page.waitForTimeout(6000);
    await shot(page, 'W1-02-created');
    const url = page.url();
    const id = (url.match(/workbench\/(sc_[0-9a-f-]+)/) || [])[1] || '';
    record('W1', { url, id, status: resp ? resp.status() : null, created: bodyText(page).then ? undefined : undefined });
    expect(id, '创建后应跳转场景详情（含 sc_ id）').toMatch(/^sc_/);
  });

  test('W2 场景定义：四类绑定 + 发布', async ({ page }) => {
    test.setTimeout(8 * 60 * 1000);
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const card = page.locator('article').filter({ hasText: SCENARIO_NAME }).first();
    await expect(card).toBeVisible({ timeout: 25000 });
    const href = (await card.locator('a').first().getAttribute('href')) || '';
    const id = (href.split('/').pop() || '').split('?')[0];
    await page.goto(`/#/workbench/${id}?tab=definition`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(6000);
    await shot(page, 'W2-01-definition');
    // 绑定组：select 的 aria-label = 组名（workspace.def.group.*）。给候选加载留 6s 每个。
    const groups = ['数据集', '本体实体', '知识库（向量检索）', '认知资产'];
    const bound: Record<string, string | null> = {};
    for (const label of groups) {
      const sel = page.getByLabel(label, { exact: true }).first();
      if (!(await sel.count())) { bound[label] = 'NO_SELECT'; continue; }
      let opts: string[] = [];
      for (let i = 0; i < 10; i++) {
        opts = await sel.locator('option').evaluateAll((os) => (os as HTMLOptionElement[]).map((o) => o.value).filter(Boolean));
        if (opts.length) break;
        await page.waitForTimeout(1500);
      }
      if (!opts.length) { bound[label] = 'NO_OPTS'; continue; }
      await sel.selectOption(opts[0]);
      await page.waitForTimeout(400);
      // 该组行内的「添加」= 紧接着 select 的按钮
      const row = sel.locator('xpath=ancestor::div[1]');
      const addBtn = row.getByRole('button', { name: /添加/ }).first();
      if (await addBtn.count()) await addBtn.click();
      await page.waitForTimeout(700);
      bound[label] = opts[0];
    }
    await shot(page, 'W2-02-bindings');
    const save = page.getByRole('button', { name: '保存', exact: true }).first();
    let saveStatus: number | null = null;
    if (await save.count()) {
      const [sr] = await Promise.all([
        page.waitForResponse((r) => /definition/.test(r.url()) && ['PUT', 'POST'].includes(r.request().method()), { timeout: 30000 }).catch(() => null),
        save.click(),
      ]);
      saveStatus = sr ? sr.status() : null;
      await page.waitForTimeout(2500);
    }
    const publish = page.getByRole('button', { name: /发布定义/ }).first();
    let pubStatus: number | null = null;
    let pubBody = '';
    if (await publish.count()) {
      const [pr] = await Promise.all([
        page.waitForResponse((r) => /publish/.test(r.url()), { timeout: 40000 }).catch(() => null),
        publish.click(),
      ]);
      pubStatus = pr ? pr.status() : null;
      pubBody = pr ? (await pr.text()).slice(0, 400) : '';
      await page.waitForTimeout(3000);
    }
    await shot(page, 'W2-03-saved-published');
    record('W2', { id, bound, saveStatus, pubStatus, pubBody, tail: (await bodyText(page)).slice(-600) });
    expect(pubStatus, '发布请求应返回 200').toBe(200);
  });

  test('W3 场景运行：问句 分析→执行', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const card = page.locator('article').filter({ hasText: SCENARIO_NAME }).first();
    await expect(card).toBeVisible({ timeout: 25000 });
    const href = (await card.locator('a').first().getAttribute('href')) || '';
    const id = (href.split('/').pop() || '').split('?')[0];
    await page.goto(`/#/workbench/${id}?tab=run`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4500);
    const qBox = page.locator('textarea').first();
    await expect(qBox).toBeVisible({ timeout: 25000 });
    await qBox.fill(QUESTION);
    const analyze = page.getByRole('button', { name: '分析问题', exact: true }).first();
    const [prep] = await Promise.all([
      page.waitForResponse((r) => /question-runs\/prepare/.test(r.url()), { timeout: 45000 }).catch(() => null),
      analyze.click(),
    ]);
    await page.waitForTimeout(9000);
    await shot(page, 'W3-01-analyzed');
    // 算法（线性回归）若可选则填时序数据
    const algoSel = page.locator('select').filter({ has: page.locator('option[value="alg-linear-regression"]') }).first();
    if (await algoSel.count()) {
      await algoSel.selectOption('alg-linear-regression');
      await page.waitForTimeout(1200);
      const inputsBox = page.getByPlaceholder('{"x":[1,2,3],"y":[3,5,7]}').first();
      if (await inputsBox.count()) {
        await inputsBox.fill(JSON.stringify({
          x: [1, 2, 3, 4, 5, 6, 7, 8],
          y: [61179.42, 38342.38, 26440.84, 11907.19, 9841.38, 8373.26, 10750.5, 11400.2],
          predictX: 9,
        }));
      }
    }
    const exec = page.getByRole('button', { name: '执行', exact: true }).first();
    await expect(exec).toBeVisible({ timeout: 20000 });
    const [runResp] = await Promise.all([
      page.waitForResponse((r) => /\/question-runs$/.test(new URL(r.url()).pathname) && r.request().method() === 'POST', { timeout: 60000 }).catch(() => null),
      exec.click(),
    ]);
    let hasHistory = false;
    for (let i = 0; i < 15; i++) {
      await page.waitForTimeout(2500);
      const t = await bodyText(page);
      if (!/暂无历史运行/.test(t)) { hasHistory = true; break; }
    }
    await shot(page, 'W3-02-executed');
    record('W3', {
      id,
      prepStatus: prep ? prep.status() : null,
      runStatus: runResp ? runResp.status() : null,
      runBody: runResp ? (await runResp.text()).slice(0, 600) : null,
      hasHistory,
      tail: (await bodyText(page)).slice(-900),
    });
    expect(hasHistory, '执行后应出现历史运行').toBeTruthy();
  });

  test('W4 预测页：WhatIf 推演', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const card = page.locator('article').filter({ hasText: SCENARIO_NAME }).first();
    await expect(card).toBeVisible({ timeout: 25000 });
    const href = (await card.locator('a').first().getAttribute('href')) || '';
    const id = (href.split('/').pop() || '').split('?')[0];
    await page.goto(`/#/workbench/${id}/forecast`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4500);
    await shot(page, 'W4-01-forecast');
    // WhatIfSimulator：canSubmit = 情景名非空 && 非 submitting（2026-11-30 实测：空名时 sim-submit 恒 disabled）
    const nameBox = page.getByPlaceholder('例如：原材料成本 +10%').first();
    let simOk = false;
    let simStatus: number | null = null;
    let simBody = '';
    if (await nameBox.count()) {
      await nameBox.fill('年底回款率下降 10%');
      // 若存在参数覆盖输入，补一条（可选，不强制）
      const varInput = page.locator('input[placeholder]').filter({ hasNot: page.locator('[data-testid]') });
      void varInput;
      const submit = page.getByTestId('sim-submit');
      await expect(submit).toBeEnabled({ timeout: 15000 });
      const [sr] = await Promise.all([
        page.waitForResponse((r) => /whatif|simulate/i.test(r.url()) && r.request().method() === 'POST', { timeout: 60000 }).catch(() => null),
        submit.click(),
      ]);
      simStatus = sr ? sr.status() : null;
      simBody = sr ? (await sr.text()).slice(0, 400) : '';
      await page.waitForTimeout(5000);
      simOk = sr !== null;
    }
    await shot(page, 'W4-02-whatif');
    record('W4', { simOk, simStatus, simBody, tail: (await bodyText(page)).slice(-700) });
  });

  test('W5 决策页：行动表单提交', async ({ page, request }) => {
    test.setTimeout(8 * 60 * 1000);
    await login(page);
    // 场景 id 从契约取（结果来自真实库；界面操作仍在决策页完成，符合「操作面=界面」）
    const lr = await request.post('http://localhost:3000/api/v1/auth/login', {
      data: { username: creds().username, password: creds().password },
    });
    const tok = (await lr.json())?.data?.accessToken as string;
    expect(tok, '登录应返回 token').toBeTruthy();
    const resp = await request.get('http://localhost:3000/api/v1/workspace/scenarios?pageSize=50', {
      headers: { Authorization: `Bearer ${tok}` },
    });
    const payload = (await resp.json())?.data;
    const list = Array.isArray(payload) ? payload : payload?.items ?? [];
    const row = list.find((s: { name?: string }) => s.name === SCENARIO_NAME);
    expect(row, '应能按名称找到演练场景').toBeTruthy();
    const id = row.id as string;
    await page.goto(`/#/workbench/${id}/decisions`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4500);
    await shot(page, 'W5-01-decisions');
    const filled: Record<string, boolean> = {};
    const owner = page.getByTestId('action-field-owner');
    if (await owner.count()) {
      // 负责人必须是真实 userId（后端 ownerUserId 校验）；用 admin 的主体 id
      await owner.fill('u-admin');
      await page.getByTestId('action-field-dueDate').fill('2026-12-20');
      await page.getByTestId('action-field-expectedImpact').fill('年底回款提升 5%，政务服务产品线待回款下降 2000 万元');
      await page.getByTestId('action-field-controlMetric').fill('dept_collection_progress_pct');
      await page.getByTestId('action-field-description').fill('经营会议决议：政务服务产品线成立回款专班，每周例会跟进。');
      filled.form = true;
      // approver 为只读展示（取自当前主体）——记录是否就绪
      filled.approverPresent = !/未识别审批人|approver_missing/.test(await bodyText(page));
      await shot(page, 'W5-02-action-form');
      const [ar] = await Promise.all([
        page.waitForResponse((r) => /\/actions$/.test(new URL(r.url()).pathname) && r.request().method() === 'POST', { timeout: 45000 }).catch(() => null),
        page.getByTestId('action-form-submit').click(),
      ]);
      filled.actionStatus = ar ? ar.status() : null;
      filled.actionBody = ar ? (await ar.text()).slice(0, 400) : '';
      await page.waitForTimeout(5000);
      filled.serverMissing = await page.getByTestId('action-form-missing').innerText().catch(() => '');
      filled.success = (await page.getByTestId('action-form-success').count()) > 0;
    }
    await shot(page, 'W5-03-action-submitted');
    record('W5', { filled, tail: (await bodyText(page)).slice(-900) });
    expect(filled.actionStatus, '行动提案 POST 应返回 200').toBe(200);
    expect(/"code"\s*:\s*0/.test(filled.actionBody || ''), '后端应返回 code=0').toBeTruthy();
  });

  test('W6 Copilot 对话（真 LLM）', async ({ page }) => {
    await login(page);
    await page.goto('/#/decision', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    // Topbar 的 Copilot 入口（aria-label 走 app.copilot.open）
    const copilotBtn = page.locator('button[aria-label*="Copilot"], button[aria-label*="copilot"], button[aria-label*="AIP"]').first();
    if (await copilotBtn.count()) { await copilotBtn.click(); await page.waitForTimeout(2500); }
    await shot(page, 'W6-01-copilot-open');
    const input = page.locator('textarea, input[type="text"]').last();
    let sent = false;
    if (await input.count()) {
      await input.fill('请简述各部门年底回款预测的关键风险点。');
      await input.press('Enter');
      sent = true;
      await page.waitForTimeout(20000);
    }
    await shot(page, 'W6-02-copilot-answer');
    const t = await bodyText(page);
    record('W6', { sent, noStub: !/Task completed:/.test(t), tail: t.slice(-1200) });
  });
});

test.describe.serial('正式演练 · A/S 横切与经营看板', () => {
  test.slow();
  test.setTimeout(10 * 60 * 1000);

  const pages: Array<[string, string, RegExp]> = [
    ['A1', '#/biz_dashboard', /经营|部门|合同|暂无数据/],
    ['A2', '#/ops_dashboard', /产值|部门|暂无数据/],
    ['S3', '#/monitor', /引擎|监控|UP|DOWN/],
    ['S4', '#/system-config', /配置|llm|模型/],
    ['S5', '#/dq_dashboard', /质量|规则|校验/],
    ['S6', '#/knowledge_view?page=govern', /画像|假设|检索/],
  ];
  for (const [id, route, probe] of pages) {
    test(`${id} 页面 ${route}`, async ({ page }) => {
      await login(page);
      await page.goto(`/${route}`, { waitUntil: 'domcontentloaded' });
      await page.waitForTimeout(4500);
      await shot(page, `${id}-page`);
      const t = await bodyText(page);
      record(id, { route, matched: probe.test(t), tail: t.slice(0, 400) });
      expect(probe.test(t), `${route} 应渲染业务内容`).toBeTruthy();
    });
  }
});
