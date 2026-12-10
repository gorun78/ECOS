import { expect, test } from '@playwright/test';
import { expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../../helpers/ecos';

/**
 * 工作台 L2 场景详情 E2E（F07-06 / F07-12 / F07-22）。
 * 2026-12-04 整改：本机已具真实栈（gateway:8080 + workspace:18090 + 前端:3000），
 * 原「本环境无栈全 skip」前提已解除，改为按真实页面断言实跑（栈不可达时由 helper 登录失败即红）。
 */
// 2026-12-07 数据清理后：原默认 p-2027-profit 从未存在于本库，默认改为现存的演练场景；
// 仍允许 ECOS_E2E_SCENARIO_ID 覆盖。
const SCENARIO_ID = process.env.ECOS_E2E_SCENARIO_ID ?? 'sc_58137249-2b8';

test.describe('workbench L2 — 场景详情', () => {
  test('场景详情三段渲染（运行/历史运行/场景状态）', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);
    await page.goto(`/#/workbench/${SCENARIO_ID}`);
    // 2026-12-04 整改注：L2 详情已收敛为「场景运行 / 历史运行 / 场景状态 / 编辑」等真实工作区，
    // 不再有「关键指标」独立卡（该卡随 L2 认知子面下线）。按真实页面断言三段业务锚点。
    await expect(page.locator('main').getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.getByText(/场景运行|场景状态/i).first()).toBeVisible();
    await expect(page.getByText(/历史运行|暂无历史运行/i).first()).toBeVisible();
    await expectNoErrorBoundary(page);
  });

  test('未找到（404）：无效 scenarioId → 显示空态而非崩溃', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/does-not-exist');
    await expect(page.getByText(/not found|未找到/i)).toBeVisible();
  });

  test('认知摘要 503 → 只渲染横幅 + traceId，绝不合成 verdict', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.route('**/api/v1/business/scenarios/*/cognition/operation-eval', (r) =>
      r.fulfill({ status: 503, contentType: 'application/json', body: JSON.stringify({ code: 'ENGINE_DISABLED', traceId: 'test-503', message: 'cognitive engine not enabled', data: null }) }),
    );
    await page.goto(`/#/workbench/${SCENARIO_ID}`);
    await expect(page.getByText(/cognitive engine|engine unavailable|认知引擎/i)).toBeVisible();
    await expect(page.locator('main').getByText('GRANTED')).toHaveCount(0);
    await expect(page.locator('main').getByText('DENIED')).toHaveCount(0);
  });
});
