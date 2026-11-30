import { test, expect, type Page } from '@playwright/test';
import { creds } from '../helpers/ecos';
import fs from 'node:fs';
import path from 'node:path';

/**
 * DIKCW 演练 · I 层（金 · 本体）/ K 层（水 · 知识）· 界面驱动（2026-11-28）
 *
 * I：本体工作台 → 新建对象类型（自动生成 custom_obj_xxx）→ 属性 Tab 加属性
 *    → 映射 Tab 选 DW 数据源（CURATED，D 层写通道自动登记）→ 智能映射 → 保存映射
 * K：知识工作台 → 知识抽取 → 预览（dry-run 真实计数）；知识图谱 → 全量构建
 */
const OUT_DIR = path.resolve(__dirname, '../../../docs/90-归档/演练-2026-11-28');
const SHOT_DIR = path.join(OUT_DIR, 'screens');
const EVIDENCE = path.join(OUT_DIR, 'ui-evidence.jsonl');
// 凭据只走 env（ECOS_USER/ECOS_PASS，见 helpers/ecos.creds），禁明文兜底——仓库规范 ecos-tests/AGENTS.md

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
  // HashRouter 下 URL 恒含 #/login，不能以 url 判定；以「登录表单消失 + 侧栏出现」为准
  const pwdGone = await page.locator('input[type="password"]').count() === 0;
  const sidebar = await page.getByText('企业认知操作系统').count() > 0;
  if (!pwdGone && !sidebar) throw new Error('登录未成功');
}

test.describe.serial('I/K 层界面演练', () => {
  test.slow();
  test.setTimeout(10 * 60 * 1000);

  test('I1 新建对象类型（界面）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    await page.getByRole('button', { name: /新建本体元素/ }).first().click();
    await page.waitForTimeout(800);
    await page.getByRole('button', { name: /^新建对象类型$/ }).first().click();
    await page.waitForTimeout(4000);
    await shot(page, 'I1-01-object-created');
    const body = await page.locator('body').innerText();
    record('I1', { created: body.includes('对象类型已创建') || body.includes('custom_obj_'), tail: body.slice(-800) });
  });

  test('I2 属性 + 映射（界面智能映射并保存）', async ({ page }) => {
    await login(page);
    await page.goto('/#/ontology_workbench', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);

    // 选中对象类型：侧栏先切「未归域」分组（新建实体 domain_id 为空），再点实体按钮
    const un0 = page.getByRole('button', { name: /未归域/ }).first();
    if (await un0.count()) { await un0.click(); await page.waitForTimeout(1500); }
    const custom = page.getByRole('button', { name: /未命名对象_|custom_obj_/ }).first();
    await expect(custom).toBeVisible({ timeout: 25000 });
    await custom.click();
    await page.waitForTimeout(2500);
    await shot(page, 'I2-01-object-selected');

    // 属性 Tab
    const propTab = page.getByRole('button', { name: /^属性定义$/ }).first();
    if (await propTab.count()) { await propTab.click(); await page.waitForTimeout(1200); }
    await shot(page, 'I2-02-props-tab');

    // 加一个属性（若已有输入框）
    const propInput = page.getByPlaceholder(/新属性中文名/).first();
    const addBtn = page.getByRole('button', { name: /添加属性/ }).first();
    // 硬断言：属性 Tab 必可见，杜绝「Tab 未切换 → 静默跳过 → 假通过」
    await expect(propInput).toBeVisible({ timeout: 15000 });
    await expect(addBtn).toBeVisible({ timeout: 15000 });
    await propInput.fill('department_id');
    await addBtn.click();
    await page.waitForTimeout(2500);
    await shot(page, 'I2-03-prop-added');

    // E48：datasets 只在挂载时拉一次；写通道新增 CURATED 载体后需刷新页面才可见
    await page.reload({ waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(3500);
    // 实体归域为「未归域 (N)」，先切该分组再点实体（E54：默认全景不列未归域实体）
    const unassigned = page.getByRole('button', { name: /未归域/ }).first();
    if (await unassigned.count()) { await unassigned.click(); await page.waitForTimeout(1500); }
    const customAgain = page.getByRole('button', { name: /未命名对象_|custom_obj_/ }).first();
    await expect(customAgain).toBeVisible({ timeout: 25000 });
    await customAgain.click();
    await page.waitForTimeout(2500);

    // 映射 Tab
    const mapTab = page.getByRole('button', { name: /^数据源映射$/ }).first();
    if (await mapTab.count()) { await mapTab.click(); await page.waitForTimeout(2000); }
    await shot(page, 'I2-04-mapping-tab');
    const mapBody = await page.locator('body').innerText();

    // 选择包含业务事实表的数据源（D 层写通道登记的 CURATED 载体）
    const dsSelect = page.locator('select').filter({ hasText: /biz_stage_fact|数据对象|选择/ }).first();
    let optionTexts: string[] = [];
    if (await dsSelect.count()) {
      optionTexts = await dsSelect.locator('option').allInnerTexts().catch(() => []);
      const wanted = optionTexts.findIndex((x) => x.includes('biz_stage_fact') || x.includes('stage_fact'));
      if (wanted >= 0) {
        await dsSelect.selectOption({ index: wanted });
        await page.waitForTimeout(2500);
      }
    }
    await shot(page, 'I2-05-dataset-chosen');

    // 智能映射
    const smart = page.getByRole('button', { name: /智能映射/ }).first();
    if (await smart.count()) { await smart.click(); await page.waitForTimeout(2000); }
    await shot(page, 'I2-06-smart-mapped');

    // 保存映射
    const save = page.getByRole('button', { name: /保存映射/ }).first();
    if (await save.count()) { await save.click(); await page.waitForTimeout(3500); }
    await shot(page, 'I2-07-mapping-saved');

    const after = await page.locator('body').innerText();
    record('I2', {
      datasetOptions: optionTexts.slice(0, 12),
      hasNoDwDataset: mapBody.includes('暂无') && mapBody.includes('数据对象'),
      saved: after.includes('映射已保存'),
      afterTail: after.slice(-700),
    });
  });

  test('K1 知识抽取预览（界面 dry-run）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?page=extract', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await shot(page, 'K1-01-extract-page');

    // K1a（E57 修复）：界面点「重建本体快照」→ 知识侧读本体最新已发布版本写快照表
    const oidBox = page.getByPlaceholder(/本体 ID（如 ont001）/).first();
    let snapOk = false;
    let snapText = '';
    if (await oidBox.count()) {
      await oidBox.fill('ont001');
      const [snapReq] = await Promise.all([
        page.waitForRequest((r) => /ontology-snapshot\/rebuild/.test(r.url()) && r.method() === 'POST',
          { timeout: 40000 }).catch(() => null),
        page.getByRole('button', { name: /^重建本体快照$/ }).first().click(),
      ]);
      await page.waitForTimeout(5000);
      const t1 = await page.locator('body').innerText();
      snapOk = /快照已重建：实体 \d+/.test(t1);
      snapText = (/快照已重建：[^\n]*/.exec(t1) || [''])[0] || (/快照重建失败：[^\n]*/.exec(t1) || [''])[0];
      record('K1a-snapshot', { fired: !!snapReq, ok: snapOk, text: snapText.slice(0, 160) });
      await shot(page, 'K1-03-snapshot-rebuilt');
    }
    expect(snapOk, '界面「重建本体快照」应成功并回显实体数').toBe(true);

    // E56：契约下拉此前恒禁用；修复后选「第一个有非空 value 的 select 条目」
    const allSelects = page.locator('select');
    const selCount = await allSelects.count();
    let picked = false;
    for (let i = 0; i < selCount && !picked; i++) {
      const sel = allSelects.nth(i);
      if (!(await sel.isEnabled().catch(() => false))) continue;
      const vals = await sel.locator('option').evaluateAll((os) =>
        (os as HTMLOptionElement[]).map((o) => o.value).filter((v) => !!v));
      if (vals.length) { await sel.selectOption(vals[0]); picked = true; await page.waitForTimeout(1000); }
    }
    record('K1-contract', { picked, selCount });
    await shot(page, 'K1-01b-contract-chosen');
    const previewBtn = page.getByRole('button', { name: /预览并提交|预览/ }).first();
    await expect(previewBtn).toBeVisible({ timeout: 20000 });
    await previewBtn.click();
    await page.waitForTimeout(6000);
    await shot(page, 'K1-02-extract-preview');
    const body = await page.locator('body').innerText();
    record('K1', { tail: body.slice(-1000) });
  });

  test('K2 图谱构建（界面全量构建）', async ({ page }) => {
    await login(page);
    await page.goto('/#/knowledge_view?tab=graph_builder', { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(4000);
    await shot(page, 'K2-01-graph-builder');
    const buildBtn = page.getByRole('button', { name: /全量构建/ }).first();
    expect(await buildBtn.count(), '图谱构建 Tab 必须有「全量构建」按钮').toBeGreaterThan(0);
    // 2026-11-28 增补（DIKCW 实证）：只断言「发出了 POST」会假绿——实测该请求可能未落到
    // KnowledgeIngestController.build（无台账行）。必须同时拿到 2xx 响应，才算界面真正受理。
    const [buildResp] = await Promise.all([
      page.waitForResponse((r) => /knowledge\/graph\/build$/.test(new URL(r.url()).pathname)
        && r.request().method() === 'POST', { timeout: 40000 }).catch(() => null),
      buildBtn.click(),
    ]);
    expect(buildResp, '「全量构建」必须得到 POST /knowledge/graph/build 的响应').not.toBeNull();
    expect(buildResp!.status(), `构建受理须 2xx，实测 ${buildResp!.status()}`).toBeLessThan(300);
    const buildBody = await buildResp!.text();
    expect(buildBody, '构建受理响应须 code=0').toContain('"code":0');
    await page.waitForTimeout(4000);
    await shot(page, 'K2-02-build-preview');
    const confirm = page.getByRole('button', { name: /确认执行/ }).first();
    if (await confirm.count()) { await confirm.click(); await page.waitForTimeout(6000); }
    await shot(page, 'K2-03-build-done');
    const body = await page.locator('body').innerText();
    record('K2', { status: buildResp!.status(), accepted: buildBody.slice(0, 200), tail: body.slice(-900) });
  });
});
