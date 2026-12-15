import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * 正式演练（2026-11-30）· C 层（木）认知 / W 层（火）场景决策 / A·S 横切
 * C：认知资产（证据→假设→信念）
 * W：新建场景 → 定义页四类知识绑定并发布 → 场景运行（问句 分析→执行 → 历史运行对比）
 *    （2026-12-14 起知识类只绑文档条目：向量库是文档知识的呈现形态，入口已下线）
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
  /** W1 创建的场景 id（serial 内共享；同名历史场景可能已无 DRAFT，不能靠名称命中） */
  let drillId = '';

  test('W1 新建场景', async ({ page }) => {
    await login(page);
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3000);
    // L1 快捷入口是 aria-label 的 Link（workspace.l1.entry.new_scenario = 新建场景）
    await page.getByLabel('新建场景').first().click({ timeout: 20000 });
    await page.waitForTimeout(1500);
    // 2026-12-12：新建入口已由模态改为整页四步向导（/workbench/new），第 1 步「下一步」即 POST 创建 DRAFT
    await expect(page.getByTestId('wizard-name')).toBeVisible({ timeout: 15000 });
    await page.getByTestId('wizard-name').fill(SCENARIO_NAME);
    await page.locator('#wizard-goal').fill(SCENARIO_GOAL);
    await shot(page, 'W1-01-create-filled');
    const [resp] = await Promise.all([
      page.waitForResponse((r) => /\/scenarios?$/.test(new URL(r.url()).pathname) && r.request().method() === 'POST', { timeout: 30000 }).catch(() => null),
      page.getByRole('button', { name: /下一步|Next/i }).first().click(),
    ]);
    await page.waitForTimeout(4000);
    await shot(page, 'W1-02-created');
    const url = page.url();
    const body = resp ? await resp.text() : '';
    let id = '';
    try { id = JSON.parse(body)?.data?.id ?? ''; } catch { /* 非 JSON 响应即红线 */ }
    record('W1', { url, id, status: resp ? resp.status() : null, respBody: body.slice(0, 300) });
    expect(resp, '应发出 POST /scenarios').toBeTruthy();
    expect(resp!.status(), '创建应返回 200').toBe(200);
    expect(id, '创建响应应含场景 id').toMatch(/^sc_/);
    drillId = id;
    // 创建成功后向导推进至第 2 步（知识库）
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 20000 });
  });

  /** 取本次演练场景 id：W1 产出的 drillId 优先；无则按名称从 L1 卡片取（历史兼容）。 */
  async function resolveDrillId(page: Page): Promise<string> {
    if (drillId) return drillId;
    await page.goto('/#/workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const card = page.locator('article').filter({ hasText: SCENARIO_NAME }).first();
    await expect(card).toBeVisible({ timeout: 25000 });
    const href = (await card.locator('a').first().getAttribute('href')) || '';
    return (href.split('/').pop() || '').split('?')[0];
  }

  test('W2 场景定义：四类知识绑定（本体/文档条目/规则/认知）+ 发布', async ({ page }) => {
    test.setTimeout(8 * 60 * 1000);
    await login(page);
    const id = await resolveDrillId(page);
    expect(id, '应能解析本次演练场景 id').toMatch(/^sc_/);
    await page.goto(`/#/workbench/${id}?tab=definition`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await expect(page.getByTestId('scenario-wizard')).toBeVisible({ timeout: 20000 });
    // 等 definition 回填完成（名称有值）再输入，避免异步重铺覆盖过早键入
    await expect(page.getByTestId('wizard-name')).toHaveValue(SCENARIO_NAME, { timeout: 20000 });
    await shot(page, 'W2-01-definition');

    // 2026-12-12：定义页已改为四步向导（第 1 步基本信息含描述/成功标准）。
    // 先补成功标准并「下一步」静默落盘，进入第 2 步知识库。
    await page.getByTestId('wizard-criteria').fill('2026 年底业绩缺口预测准确率 ≥ 85%\n各重点部门跟进覆盖率 100%');
    const nextBtn = () => page.getByRole('button', { name: /下一步|Next/i }).first();
    const [saveResp] = await Promise.all([
      page.waitForResponse((r) => /\/definition$/.test(new URL(r.url()).pathname) && r.request().method() === 'PUT', { timeout: 30000 }).catch(() => null),
      nextBtn().click(),
    ]);
    const saveStatus = saveResp ? saveResp.status() : null;
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 20000 });
    await shot(page, 'W2-02-knowledge');

    // 四类知识区各绑一项（弹窗选择器：组卡内「选择」按钮 → 候选首条）。
    // 2026-12-14：知识类只绑文档条目（knowledgeArticles）；向量库入口已下线。
    const groups = ['objectTypes', 'knowledgeArticles', 'cognitiveAssets', 'ruleSets'] as const;
    const bound: Record<string, string | null> = {};
    for (const g of groups) {
      const card = page.getByTestId(`wizard-kb-${g}`);
      if (!(await card.count())) { bound[g] = 'NO_CARD'; continue; }
      const pick = card.getByRole('button', { name: /选择|Select/ }).first();
      if (!(await pick.count())) { bound[g] = 'NO_PICK'; continue; }
      await pick.click();
      const dialog = page.getByRole('dialog').filter({ hasText: /选择资产/ }).first();
      await expect(dialog).toBeVisible({ timeout: 15000 });
      // 候选行按钮带 w-full 类（头部关闭/底部深链均非 w-full）；加载中先等，空态如实记录
      const candidate = dialog.locator('button[class*="w-full"]').first();
      try {
        await candidate.waitFor({ state: 'visible', timeout: 15000 });
        await candidate.click();
        await page.waitForTimeout(500);
        bound[g] = 'PICKED';
      } catch {
        bound[g] = /暂无/.test(await dialog.innerText().catch(() => '')) ? 'EMPTY' : 'NO_OPTS';
        await page.keyboard.press('Escape');
        await page.waitForTimeout(300);
      }
    }
    await shot(page, 'W2-03-bindings');

    // 第 2 步 → 第 3 步（心智模型）：选第一个模型并填一个输入参数
    await nextBtn().click();
    await expect(page.getByTestId('wizard-step-model')).toBeVisible({ timeout: 20000 });
    const firstModel = page.getByRole('radio').first();
    if (await firstModel.count()) {
      await firstModel.click();
      await page.waitForTimeout(600);
    }
    await nextBtn().click();
    await expect(page.getByTestId('wizard-step-publish')).toBeVisible({ timeout: 20000 });
    await shot(page, 'W2-04-publish-step');

    // 第 4 步：发布定义（底栏常驻；发布前内部先 PUT 再 POST publish）
    const publish = page.getByRole('button', { name: /发布定义/ }).first();
    await expect(publish).toBeVisible({ timeout: 15000 });
    let pubStatus: number | null = null;
    let pubBody = '';
    {
      const [pr] = await Promise.all([
        page.waitForResponse((r) => /publish/.test(r.url()), { timeout: 40000 }).catch(() => null),
        publish.click(),
      ]);
      pubStatus = pr ? pr.status() : null;
      pubBody = pr ? (await pr.text()).slice(0, 400) : '';
      await page.waitForTimeout(3000);
    }
    await shot(page, 'W2-05-saved-published');
    record('W2', { id, bound, saveStatus, pubStatus, pubBody, tail: (await bodyText(page)).slice(-600) });
    expect(saveStatus, '第 1 步「下一步」应触发 PUT definition 200').toBe(200);
    expect(pubStatus, '发布请求应返回 200').toBe(200);
  });

  test('W3 场景运行：问句 分析→执行', async ({ page }) => {
    await login(page);
    const id = await resolveDrillId(page);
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
    const id = await resolveDrillId(page);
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
    // 场景 id 优先取本次 W1 产出；无则按名称从真实库解析（历史兼容）
    let id = drillId;
    if (!id) {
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
      id = row.id as string;
    }
    expect(id, '应有可用场景 id').toMatch(/^sc_/);
    await page.goto(`/#/workbench/${id}/decisions`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4500);
    await shot(page, 'W5-01-decisions');
    const filled: Record<string, unknown> = {};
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
    expect(/"code"\s*:\s*0/.test(String(filled.actionBody ?? '')), '后端应返回 code=0').toBeTruthy();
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
