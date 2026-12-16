import { expect, test } from '@playwright/test';
import { expectHealthyPage, expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../helpers/ecos';

/**
 * 迁移自 ecos-tests/data-workbench-pipeline-smoke.mjs 的浏览器面（断言 J / K / L 对应）。
 *
 * 【迁移时修正的历史失真】原 `.mjs` 打开 `/#/databench/pipeline` 并 `waitForSelector('table')`，
 *   且把"找不到表格"当空态放行 —— 实测该路由不存在（`main.tsx:139` 只有 `data-workbench`），
 *   落地页是「战略目标」，所以 J/K 一直是**空转通过**。
 *   现按真实实现定位：`ecos_frontend/src/pages/DataWorkbenchLayout.tsx:69~75`（Tab 侧栏）+
 *   `tabs/PipelineBuilderTab.tsx:96~145`（列表为按钮项，非 `<table>`）+
 *   `PipelineFlowEditor.tsx:615~632`（NodePalette + ReactFlow 画布）。
 *
 * 前置：gateway :8080 + sysman/security-engine :18081 + 前端 :3000 已启动；locale 由 injectAuth 固定为 zh。
 */

const TAB = { zh: '数据管道', en: 'Data Pipelines' };
const LIST_TITLE = { zh: '管道与同步任务', en: 'Pipelines' };
const PALETTE_TITLE = { zh: '节点工具栏', en: 'Node Palette' };
const EMPTY_HINT = { zh: '暂无管道', en: 'No pipelines' };

test.describe('数据管道构建器（/#/data-workbench → 数据管道 Tab）', () => {
  test.beforeEach(async ({ page, context, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });

    const tab = page.getByRole('button', { name: new RegExp(`${TAB.zh}|${TAB.en}`) }).first();
    await expect(tab, '工作台侧栏未出现「数据管道」Tab（dw.tab.pipeline_builder）').toBeVisible({ timeout: 30_000 });
    await tab.click();
    await expect(
      page.getByRole('heading', { name: new RegExp(`${LIST_TITLE.zh}|${LIST_TITLE.en}`) })
        .or(page.getByText(new RegExp(`${LIST_TITLE.zh}|${LIST_TITLE.en}`)))
        .first(),
      '管道列表面板未渲染'
    ).toBeVisible({ timeout: 15_000 });
  });

  test('J 列表加载（空库空态可接受，但列表面板与新建入口必须渲染）', async ({ page }) => {
    const rows = await page.getByText(new RegExp(`${EMPTY_HINT.zh}|${EMPTY_HINT.en}`)).count();
    test.info().annotations.push({ type: 'list-state', description: rows > 0 ? '空态（暂无管道）' : '有数据' });
    await expect(page.getByRole('button', { name: /新建|New|Create/ }).first(), '「新建」入口缺失').toBeVisible();
    await expectNoErrorBoundary(page);
    expectHealthyPage(page);
  });

  test('K 新建 → ReactFlow 画布与节点工具栏渲染', async ({ page }) => {
    await page.getByRole('button', { name: /新建|New|Create/ }).first().click();

    await expect(page.locator('.react-flow').first(), 'ReactFlow 画布未渲染').toBeVisible({ timeout: 15_000 });
    await expect(
      page.getByText(new RegExp(`${PALETTE_TITLE.zh}|${PALETTE_TITLE.en}`)).first(),
      'NodePalette 节点工具栏未渲染'
    ).toBeVisible({ timeout: 15_000 });
    expectHealthyPage(page);
  });

  test('L 页面健康（console 无 error、无意外 4xx/5xx，铁律 V4）', async ({ page }) => {
    await page.reload({ waitUntil: 'load' });
    // SPA 重新挂载需要时间：先等首个文本节点出现（超时即判失败），再跑严格断言，避免"未渲染"误判为"空白"
    await page.waitForFunction(() => (document.body?.innerText ?? '').trim().length > 0, null, { timeout: 15_000 });
    await expectNoErrorBoundary(page);
    expectHealthyPage(page);
  });
});

test.describe('编辑器全屏（管道画布 / 同步任务详情）', () => {
  test.beforeEach(async ({ page, context, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);
    await page.goto('/#/data-workbench', { waitUntil: 'domcontentloaded' });
    const tab = page.getByRole('button', { name: new RegExp(`${TAB.zh}|${TAB.en}`) }).first();
    await expect(tab).toBeVisible({ timeout: 30_000 });
    await tab.click();
  });

  test('M 管道画布全屏切换：全屏层 Portal 到 body 并覆盖全视口 → Esc 退出还原', async ({ page }) => {
    await page.getByRole('button', { name: /新建|New|Create/ }).first().click();
    await expect(page.locator('.react-flow').first(), 'ReactFlow 画布未渲染').toBeVisible({ timeout: 15_000 });

    const fsBtn = page.getByRole('button', { name: /全屏编辑|Fullscreen/ }).first();
    await expect(fsBtn, '工具栏缺「全屏编辑」按钮').toBeVisible();
    await fsBtn.click();

    // 严格口径（先前弱断言曾漏过真缺陷）：全屏层必须是 body 直接子节点且矩形=全视口，
    // 左侧点必须命中全屏层（证明真遮盖应用侧栏，而非只在右栏内放大）。
    const stat = await page.evaluate(() => {
      const host = document.body.querySelector(':scope > div.fixed.inset-0');
      if (!host) return null;
      const r = host.getBoundingClientRect();
      const hit = document.elementFromPoint(10, Math.floor(window.innerHeight / 2));
      return {
        x: r.x, y: r.y, w: r.width, h: r.height, vw: window.innerWidth, vh: window.innerHeight,
        coversLeft: !!hit && (host === hit || host.contains(hit)),
        z: getComputedStyle(host).zIndex,
      };
    });
    expect(stat, '全屏层未 Portal 到 body（祖先包含块/裁剪导致假全屏）').not.toBeNull();
    expect(stat!.x).toBe(0);
    expect(stat!.y).toBe(0);
    expect(Math.abs(stat!.w - stat!.vw), `全屏宽 ${stat!.w} ≠ 视口 ${stat!.vw}`).toBeLessThanOrEqual(1);
    expect(Math.abs(stat!.h - stat!.vh), `全屏高 ${stat!.h} ≠ 视口 ${stat!.vh}`).toBeLessThanOrEqual(1);
    expect(stat!.coversLeft, '全屏层未遮盖左侧应用侧栏（elementFromPoint 未命中全屏层）').toBe(true);
    expect(stat!.z).toBe('100');
    await expect(
      page.getByRole('button', { name: /退出全屏|Exit fullscreen/ }).first(),
      '全屏态按钮未切到「退出全屏」'
    ).toBeVisible();

    await page.keyboard.press('Escape');
    await expect(page.locator('.fixed.inset-0.z-\\[100\\]'), 'Esc 未退出全屏').toHaveCount(0, { timeout: 5_000 });
    const back = await page.locator('.react-flow').first().boundingBox();
    expect(back, 'Esc 后画布未还原').not.toBeNull();
  });

  test('N 同步任务详情面板全屏：Portal 覆盖视口 → Esc 退出后详情仍在', async ({ page }) => {
    // 同步任务创建弹窗（AddSyncModal）当前无 UI 入口，用户可达的同步面=列表详情面板。
    // 接口没数据时用 route 注入一条 mock（仅内存，不落库），保证断言跑在真实组件上。
    await page.route('**/api/integration/metadata**', async (route) => {
      const resp = await route.fetch();
      const json = await resp.json();
      const data = json?.data ?? json;
      data.syncTasks = [{
        id: 'e2e-sync-fs-001', name: 'E2E 同步任务', sourceConnectionId: 'c1',
        sourceTable: 'public.e2e_src', targetTable: 'e2e_tgt', syncMode: 'full',
        schedule: '0 */6 * * *', status: 'idle',
      }];
      await route.fulfill({ response: resp, json: json?.data ? { ...json, data } : data });
    });
    await page.reload({ waitUntil: 'domcontentloaded' });
    await page.getByRole('button', { name: new RegExp(`${TAB.zh}|${TAB.en}`) }).first().click();

    await page.locator('button:has-text("E2E 同步任务")').first().click({ timeout: 15_000 });
    const fsBtn = page.getByRole('button', { name: /全屏编辑|Fullscreen/ }).first();
    await expect(fsBtn, '同步任务详情缺全屏按钮').toBeVisible({ timeout: 10_000 });
    await fsBtn.click();

    const stat = await page.evaluate(() => {
      const host = document.body.querySelector(':scope > div.fixed.inset-0');
      if (!host) return null;
      const r = host.getBoundingClientRect();
      // 圆角容器：采样点内移到 12px，避免圆角弧外像素穿透造成误判
      const pts = [[12, 12], [r.width - 12, 12], [12, r.height - 12], [r.width / 2, r.height / 2]];
      return {
        w: r.width, h: r.height, vw: window.innerWidth, vh: window.innerHeight,
        allCovered: pts.every(([x, y]) => { const el = document.elementFromPoint(x, y); return !!el && host.contains(el); }),
      };
    });
    expect(stat, '全屏层未 Portal 到 body').not.toBeNull();
    expect(Math.abs(stat!.w - stat!.vw), `全屏宽 ${stat!.w} ≠ 视口 ${stat!.vw}`).toBeLessThanOrEqual(1);
    expect(Math.abs(stat!.h - stat!.vh), `全屏高 ${stat!.h} ≠ 视口 ${stat!.vh}`).toBeLessThanOrEqual(1);
    expect(stat!.allCovered, '全屏层未遮盖视口（elementFromPoint 未命中）').toBe(true);

    await page.keyboard.press('Escape');
    await expect(page.locator('.fixed.inset-0.z-\\[100\\]'), 'Esc 未退出全屏').toHaveCount(0, { timeout: 5_000 });
    await expect(fsBtn, 'Esc 退全屏后详情面板应保留').toBeVisible();
  });
});
