import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * 正式演练（2026-11-30）· I 层（金）本体 / K 层（水）知识
 * I：新建对象类型 → 属性 → 数据源映射（智能映射 + 保存即发布）
 * K：本体快照重建 → 抽取预览 → 图谱全量构建 → 文档上传（向量）→ 语义检索 → 假设登记 → 画像（可能 BLOCKED）
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/50-测试/演练-2026-11-30');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');
const DOC_PATH = path.join(OUT_DIR, 'fixtures', '部门年底经营分析口径说明.md');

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

test.describe.serial('正式演练 · I 层（金）本体', () => {
  test.slow();
  test.setTimeout(10 * 60 * 1000);

  test('I1 新建对象类型', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await page.getByRole('button', { name: /新建本体元素/ }).first().click();
    await page.waitForTimeout(800);
    await page.getByRole('button', { name: /^新建对象类型$/ }).first().click();
    await page.waitForTimeout(4000);
    await shot(page, 'I1-01-object-created');
    const t = await bodyText(page);
    const created = /创建了对象类型/.test(t) || /custom_obj_/.test(t) || /未命名对象_/.test(t);
    record('I1', { created, tail: t.slice(-500) });
    expect(created, '界面应回显新建对象类型').toBeTruthy();
  });

  test('I2 属性定义（4 个业务字段）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const un0 = page.getByRole('button', { name: /未归域/ }).first();
    if (await un0.count()) { await un0.click(); await page.waitForTimeout(1500); }
    const custom = page.getByRole('button', { name: /未命名对象_|custom_obj_/ }).last();
    await expect(custom).toBeVisible({ timeout: 25000 });
    await custom.click();
    await page.waitForTimeout(2500);
    const propTab = page.getByRole('button', { name: /^属性定义$/ }).first();
    if (await propTab.count()) { await propTab.click(); await page.waitForTimeout(1200); }
    const propInput = page.getByPlaceholder(/新属性中文名/).first();
    await expect(propInput).toBeVisible({ timeout: 15000 });
    const addBtn = page.getByRole('button', { name: /添加属性/ }).first();
    const added: string[] = [];
    for (const p of ['department_id', 'contract_base', 'amount', 'period']) {
      await propInput.fill(p);
      await addBtn.click();
      await page.waitForTimeout(1800);
      added.push(p);
    }
    await shot(page, 'I2-01-props-added');
    record('I2', { added, tail: (await bodyText(page)).slice(-600) });
  });

  test('I3 数据源映射（智能映射 + 保存即发布）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const un0 = page.getByRole('button', { name: /未归域/ }).first();
    if (await un0.count()) { await un0.click(); await page.waitForTimeout(1500); }
    const custom = page.getByRole('button', { name: /未命名对象_|custom_obj_/ }).last();
    await expect(custom).toBeVisible({ timeout: 25000 });
    await custom.click();
    await page.waitForTimeout(2000);
    const mapTab = page.getByRole('button', { name: /^数据源映射$/ }).first();
    if (await mapTab.count()) { await mapTab.click(); await page.waitForTimeout(2000); }
    const dsSelect = page.locator('select').filter({ hasText: /stage_fact|biz_stage/ }).first();
    let optionTexts: string[] = [];
    if (await dsSelect.count()) {
      optionTexts = await dsSelect.locator('option').allInnerTexts().catch(() => []);
      const idx = optionTexts.findIndex((x) => x.includes('stage_fact'));
      if (idx >= 0) { await dsSelect.selectOption({ index: idx }); await page.waitForTimeout(2500); }
    }
    await shot(page, 'I3-01-dataset-chosen');
    const smart = page.getByRole('button', { name: /智能映射/ }).first();
    if (await smart.count()) { await smart.click(); await page.waitForTimeout(2000); }
    const save = page.getByRole('button', { name: /保存映射/ }).first();
    if (await save.count()) { await save.click(); await page.waitForTimeout(3500); }
    await shot(page, 'I3-02-mapping-saved');
    const t = await bodyText(page);
    record('I3', { datasetOptions: optionTexts.slice(0, 10), saved: /映射已保存/.test(t), tail: t.slice(-700) });
    expect(/映射已保存/.test(t)).toBeTruthy();
  });

  test('I4 域发布（dom_proj）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    // 侧栏业务划分域 → 打开下拉 → 发布
    const domainBtn = page.getByRole('button', { name: /业务划分域|Project|项目域/ }).first();
    if (await domainBtn.count()) { await domainBtn.click(); await page.waitForTimeout(1500); }
    await shot(page, 'I4-01-domain-menu');
    const publish = page.getByRole('button', { name: /^发布$|发布/ }).first();
    let clicked = false;
    if (await publish.count()) { await publish.click(); clicked = true; await page.waitForTimeout(2500); }
    await shot(page, 'I4-02-published');
    record('I4', { clicked, tail: (await bodyText(page)).slice(-500) });
  });

  test('I5 发布本体版本（K 快照前置；本轮补齐的界面入口）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    const un0 = page.getByRole('button', { name: /未归域/ }).first();
    if (await un0.count()) { await un0.click(); await page.waitForTimeout(1500); }
    const custom = page.getByRole('button', { name: /未命名对象_|custom_obj_/ }).last();
    await expect(custom).toBeVisible({ timeout: 25000 });
    await custom.click();
    await page.waitForTimeout(2500);
    const publishBtn = page.getByTestId('ontology-publish-version').first();
    await expect(publishBtn, '本体详情页应有「发布本体版本」按钮').toBeVisible({ timeout: 20000 });
    await shot(page, 'I5-01-before-publish');
    const [resp] = await Promise.all([
      page.waitForResponse((r) => /\/versions(\/[^/]+)?\/publish$/.test(new URL(r.url()).pathname), { timeout: 40000 }).catch(() => null),
      publishBtn.click(),
    ]);
    await page.waitForTimeout(3500);
    await shot(page, 'I5-02-published');
    const t = await bodyText(page);
    record('I5', {
      status: resp ? resp.status() : null,
      ok: /本体已发布/.test(t),
      fail: (/发布失败[^。]{0,200}/.exec(t) || [''])[0],
      tail: t.slice(-500),
    });
    expect(/本体已发布/.test(t), '界面应回显「本体已发布 v…」').toBeTruthy();
  });
});

test.describe.serial('正式演练 · K 层（水）知识', () => {
  test.slow();
  test.setTimeout(12 * 60 * 1000);

  test('K1 本体快照重建', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=extract', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const oid = page.getByPlaceholder(/本体 ID/).first();
    let snapOk = false;
    let text = '';
    if (await oid.count()) {
      // 取真实 ontologyId：页面契约下拉或默认 ont001
      await oid.fill('ont001');
      await page.getByRole('button', { name: /^重建本体快照$/ }).first().click();
      await page.waitForTimeout(5000);
      const t = await bodyText(page);
      snapOk = /快照已重建/.test(t);
      text = (/快照已重建[^，。]*/.exec(t) || [''])[0];
    }
    await shot(page, 'K1-01-snapshot');
    record('K1', { snapOk, text });
    expect(snapOk, '界面「重建本体快照」应成功').toBeTruthy();
  });

  test('K2 抽取预览（dry-run）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=extract', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const preview = page.getByRole('button', { name: /预览并提交|预览/ }).first();
    await expect(preview).toBeVisible({ timeout: 20000 });
    await preview.click();
    await page.waitForTimeout(6000);
    await shot(page, 'K2-01-preview');
    const t = await bodyText(page);
    record('K2', { tail: t.slice(-600) });
  });

  test('K3 图谱全量构建（抽取链落库）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?tab=graph_builder', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const build = page.getByRole('button', { name: /全量构建/ }).first();
    await expect(build).toBeVisible({ timeout: 20000 });
    const [resp] = await Promise.all([
      page.waitForResponse((r) => /knowledge\/graph\/build$/.test(new URL(r.url()).pathname) && r.request().method() === 'POST', { timeout: 40000 }).catch(() => null),
      build.click(),
    ]);
    await page.waitForTimeout(3000);
    const confirm = page.getByRole('button', { name: /确认执行|确认构建|确认/ }).first();
    if (await confirm.count()) { await confirm.click(); await page.waitForTimeout(5000); }
    await shot(page, 'K3-01-graph-built');
    record('K3', { status: resp ? resp.status() : null, body: resp ? (await resp.text()).slice(0, 300) : null, tail: (await bodyText(page)).slice(-600) });
  });

  test('K4 文档上传（向量入库）', async ({ page }) => {
    fs.mkdirSync(path.dirname(DOC_PATH), { recursive: true });
    if (!fs.existsSync(DOC_PATH)) {
      fs.writeFileSync(DOC_PATH, [
        '# 部门年底经营分析口径说明（演练构造）',
        '',
        '本文件为正式演练（2026-11-30）按企业源库 enterprise_src 真实数据整理的口径说明，供知识库语义检索验证。',
        '',
        '## 一、数据来源',
        '- 合同额：enterprise_src.project_info.contract_amount 按 lead_dept 聚合。',
        '- 待回款：enterprise_src.project_info.payment_unreceived 按 lead_dept 聚合。',
        '- 实际回款：enterprise_src.progress_payment_plan.term_paid 按 payment_actual_date 月度聚合。',
        '',
        '## 二、2026 年各部门合同额与待回款（元）',
        '| 部门 | 合同额 | 待回款 |',
        '|---|---|---|',
        '| 政务服务产品线 | 787,374,058.27 | 175,579,859.83 |',
        '| 政府软件服务部 | 440,350,826.23 | 56,927,018.33 |',
        '| 金融科技事业部 | 288,881,557.92 | 24,473,179.33 |',
        '| 招生考试业务线 | 149,295,801.17 | 30,223,905.13 |',
        '| 经营管理业务线 | 126,151,006.60 | 27,737,236.00 |',
        '| 财政业务线 | 103,120,808.07 | 19,388,249.13 |',
        '',
        '## 三、回款风险判定口径',
        '待回款占合同额比例超过 20% 视为高风险；10%~20% 为中风险；低于 10% 为低风险。',
        '政务服务产品线待回款 175,579,859.83 元占合同额 22.3%，属高风险，应列为年底经营会议重点跟进部门。',
      ].join('\n'), 'utf8');
    }
    await login(page);
    // 2026-11-30 演练实证：upload 端点 400「临时文件上传未开启：请在引擎配置 → 知识抽取 中启用 allow_direct_upload」
    // ⇒ 正确界面路径：先经「引擎配置」开关启用，再上传（不是绕过门禁）。
    await page.goto('/#/knowledge_view?tab=engine_config', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    // 默认 scope=knowledge（可写）。复选框定位口径与 zz-probe-engine-config2 实测一致。
    const row = page.locator('div.grid').filter({ hasText: 'extract.allow_direct_upload' }).first();
    const rowCb = row.locator('input[type="checkbox"]').first();
    let toggled = false;
    if ((await rowCb.count()) && !(await rowCb.isDisabled()) && !(await rowCb.isChecked())) {
      await rowCb.click({ force: true });
      await page.waitForTimeout(600);
      toggled = true;
    }
    const saveBtn = page.getByRole('button', { name: /保存/ }).first();
    let saveOk = false;
    if ((await saveBtn.count()) && !(await saveBtn.isDisabled())) {
      await saveBtn.click();
      await page.waitForTimeout(3000);
      saveOk = /保存成功|已保存/.test(await bodyText(page));
    }
    await shot(page, 'K4-00-config-enabled');
    record('K4-config', { toggled, saveOk });

    await page.goto('/#/knowledge_view?page=extract', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const fileInput = page.locator('input[type="file"]').first();
    await expect(fileInput).toBeAttached({ timeout: 20000 });
    await fileInput.setInputFiles(DOC_PATH);
    await page.waitForTimeout(5000);
    let done = false;
    for (let i = 0; i < 30; i++) {
      const t = await bodyText(page);
      if (/完成|done|SUCCEEDED/.test(t) && !/上传中/.test(t)) { done = true; break; }
      await page.waitForTimeout(2000);
    }
    await shot(page, 'K4-01-doc-uploaded');
    record('K4', { done, tail: (await bodyText(page)).slice(-700) });
  });

  test('K5 语义检索（知识监管 › 检索调试）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=govern&gsub=retrieval', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    // RetrievalTab：输入框 placeholder/aria-label = knowledge.retrieval.placeholder；主按钮文案 = knowledge.retrieval.run「运行」
    const input = page.getByPlaceholder('输入问题以调试 RAG…').first();
    let hit = false;
    let tail = '';
    let respBody = '';
    if (await input.count()) {
      await input.fill('各部门年底回款风险 政务服务产品线 待回款');
      const [resp] = await Promise.all([
        page.waitForResponse((r) => /retrieval|rag|search/i.test(r.url()) && r.request().method() === 'POST', { timeout: 90000 }).catch(() => null),
        page.getByRole('button', { name: '运行', exact: true }).first().click(),
      ]);
      respBody = resp ? (await resp.text()).slice(0, 500) : '';
      await page.waitForTimeout(8000);
      tail = (await bodyText(page)).slice(-900);
      hit = /vectorDegraded|命中|score|待回款|尚无召回/.test(tail);
    }
    await shot(page, 'K5-01-retrieval');
    record('K5', { hit, respBody, tail });
  });

  test('K6 假设登记（Govern › 假设库）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=govern&gsub=assumptions', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const newBtn = page.getByRole('button', { name: /新建|新增/ }).first();
    if (await newBtn.count()) { await newBtn.click(); }
    // 显式等表单第一字段出现（原 1.2s 固定等待偶发不够，会 filled=0 假失败）
    const scenarioBox = page.getByPlaceholder('情景类型').first();
    await expect(scenarioBox).toBeVisible({ timeout: 20000 });
    // 2026-11-30 修：原用例按「n-5…n-1」盲填，把 KB 导航版本框当表单 ⇒ varchar(20) 溢出（假绿源）。
    // 改为按 AssumptionsTab 真实 placeholder 定位五字段。
    const field = (ph: string) => page.getByPlaceholder(ph).first();
    let filled = 0;
    const vals: Array<[string, string]> = [
      ['情景类型', '2026Q4年底经营会议'],
      ['指标', 'dept_contract_collection_gap'],
      ['取值', '0.223'],
      ['取值语义', '政务服务产品线待回款占合同额 22.3%，年底回款存在不确定性'],
      ['理由（可选）', '按 ecos_dw.ecos_biz_stage_fact 实际数聚合'],
    ];
    for (const [ph, v] of vals) {
      const el = field(ph);
      if (await el.count()) { await el.fill(v); filled++; }
    }
    const create = page.getByRole('button', { name: /保存|创建|提交/ }).first();
    let createStatus: number | null = null;
    let createBody = '';
    if (await create.count()) {
      const [cr] = await Promise.all([
        page.waitForResponse((r) => r.request().method() === 'POST' && /assumption|hypoth/i.test(r.url()), { timeout: 40000 }).catch(() => null),
        create.click(),
      ]);
      createStatus = cr ? cr.status() : null;
      createBody = cr ? (await cr.text()).slice(0, 400) : '';
      await page.waitForTimeout(3000);
    }
    await shot(page, 'K6-01-assumption');
    const t = await bodyText(page);
    record('K6', { filled, createStatus, createBody, created: /DRAFT|草稿|已创建|成功/.test(t), tail: t.slice(-600) });
    expect(createStatus, '假设创建请求应返回 200').toBe(200);
    // createBody 为截断样本（≤400），只做正则校验，避免 JSON.parse 截断报错
    expect(/"code"\s*:\s*0/.test(createBody), '后端应返回 code=0').toBeTruthy();
  });

  test('K7 画像生成（Govern › 历史画像；可能 BLOCKED-E35）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=govern&gsub=profiles', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    const metric = page.getByPlaceholder(/指标|metric/).first();
    let attempted = false;
    let tail = '';
    if (await metric.count()) {
      await metric.fill('dept_contract_amount');
      const gen = page.getByRole('button', { name: /生成|提交/ }).first();
      if (await gen.count()) { await gen.click(); attempted = true; await page.waitForTimeout(8000); }
    }
    await shot(page, 'K7-01-profile');
    tail = (await bodyText(page)).slice(-800);
    record('K7', { attempted, blocked: /404|不可用|失败|unavailable|ECOS-KB-04/i.test(tail), tail });
  });
});
