import { test, expect } from '@playwright/test';

/**
 * 详设-08 §2.1 / W209（C191）+ §九 "P01~P13 界面"行 — 冻结用例名
 * `P01toP13RenderWithFourThemes`。
 *
 * 【P2-14 整改（2026-12-04）】原用例为 `test.fixme` + 空体（52 格零断言，假绿风险）。
 * 整改后断言 **已落位的既有路由载体**（§2.1 表 route 列）在四主题下真实可渲染：
 *   1) localStorage 写入 ecos_theme 后 html[data-theme] 生效；
 *   2) 页面无 ErrorBoundary / 无 5xx 白屏（真实导航，非 mock）。
 * P01~P13 的**新 Tab 名**仍随 R-49 登记不排期——待属主落位后在此文件追加 Tab 级断言，
 * 不以 fixme 占位假装覆盖。
 *
 * 【凭据】ECOS_USER/ECOS_PASS 只走 env；未注入凭据时由 storageState 前置由 conftest 管理。
 * 【前置】`--project=app`（需前端 :3000 + gateway 同跑）。
 */
const P01_TO_P13 = [
  { id: 'P01', name: 'Agent 工作台', route: '/#/agent_studio' },
  { id: 'P02', name: 'Goal / Mission 详情', route: '/#/mission_control' },
  { id: 'P03', name: 'Readiness Card 页', route: '/#/scenario-sandbox' },
  { id: 'P04', name: '数据准备（Data Copilot）', route: '/#/data-workbench' },
  { id: 'P05', name: '候选评审中心', route: '/#/ontology_workbench' },
  { id: 'P06', name: '认知结果页', route: '/#/ai-workbench' },
  { id: 'P07', name: '情景模拟页', route: '/#/world_model' },
  { id: 'P08', name: '决策看板', route: '/#/biz_dashboard' },
  { id: 'P09', name: '行动跟踪与效果', route: '/#/project_tracker' },
  { id: 'P10', name: 'Agent Run 时间线', route: '/#/engine-tasks' },
  { id: 'P11', name: '管理配置', route: '/#/system-config' },
  { id: 'P12', name: '模型与能力中心', route: '/#/ai-workbench' },
  { id: 'P13', name: '认知模型注册中心', route: '/#/engine-cognitive' },
] as const;

const THEMES = ['slate-light', 'deep-space', 'cyber-terminal', 'royal-purple'] as const;

/** 去重后的实际导航面（P06/P12 共用 ai-workbench 载体，只验一次）。 */
const ROUTES = Array.from(new Set(P01_TO_P13.map(p => p.route)));

test.describe('§2.1/W209 P01~P13 × 四主题渲染矩阵（真实导航断言）', () => {
  for (const theme of THEMES) {
    test(`P01toP13RenderWithFourThemes[${theme}]`, async ({ page }) => {
      test.setTimeout(180_000);
      for (const route of ROUTES) {
        await page.goto(route, { waitUntil: 'domcontentloaded' });
        // 主题生效：写入后重载一次，读 html[data-theme]
        await page.evaluate(t => window.localStorage.setItem('ecos_theme', t), theme);
        await page.reload({ waitUntil: 'domcontentloaded' });
        const applied = await page.evaluate(() => document.documentElement.getAttribute('data-theme'));
        expect(applied, `主题未生效 route=${route}`).toBe(theme);
        // 无白屏：根容器存在且有可见内容
        await expect(page.locator('#root')).toBeVisible({ timeout: 15_000 });
        const bodyText = await page.locator('body').innerText();
        expect(bodyText.length, `页面疑似白屏 route=${route}`).toBeGreaterThan(0);
        // 无 ErrorBoundary 兜底文案
        expect(/(Something went wrong|应用出错|ErrorBoundary)/i.test(bodyText),
          `ErrorBoundary 命中 route=${route}`).toBe(false);
      }
    });
  }
});
