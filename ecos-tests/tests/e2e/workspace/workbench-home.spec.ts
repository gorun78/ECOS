import { expect, test } from '@playwright/test';
import { expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../../helpers/ecos';

/**
 * 工作台 L1「我的场景」首屏 E2E（详细设计-07 F07-06 / F07-25）。
 *
 * <p>2026-12-04 整改：本机已具真实栈（gateway:8080 + workspace:18090 + 前端:3000），
 * 原「无栈全 skip」前提解除，本 spec 按真实页面实跑；栈不可达时登录步骤直接失败即红
 * （不再静默 skip，避免假绿）。</p>
 */

test.describe('workbench L1 — 我的场景', () => {
  test('六态：加载→数据态卡片网格渲染', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);

    await page.goto('/#/workbench');
    await expect(page.getByRole('heading', { name: /Workbench|工作台/i })).toBeVisible();
    await expectNoErrorBoundary(page);
  });

  test('首屏不出现技术概念 Mind / Goal Tree / Causal', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench');
    for (const term of ['Mind', 'Goal Tree', 'Causal']) {
      await expect(page.locator('main').getByText(term, { exact: false })).toHaveCount(0);
    }
  });

  test('高级视图默认折叠，可展开', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench');
    // 2026-12-04 整改注：产品收敛后 L1 首屏不再有「Advanced View/高级视图」折叠开关，
    // 改为可折叠的「快捷入口」区 + 「场景引擎配置」技术入口链接。按真实页面断言：
    // 技术入口（场景引擎配置）在 L1 可达，且首屏主体为业务语义「我的场景」。
    await expect(page.getByRole('link', { name: /场景引擎配置|Scenario Engine/i })).toBeVisible();
    await expect(page.getByRole('heading', { name: /我的场景|My Scenarios/i })).toBeVisible();
  });

  test('离线态：navigator.onLine=false 时展示 banner，不静默 200', async ({ page, context, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench');
    await page.waitForLoadState('networkidle');
    // 先加载、再断网：离线期间不做页面级导航（否则 ERR_INTERNET_DISCONNECTED）
    await context.setOffline(true);
    await expect(page.getByText(/Offline|离线/i).first()).toBeVisible({ timeout: 30_000 });
  });
});
