import { expect, test } from '@playwright/test';
import { expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../helpers/ecos';

/**
 * 详设-08 §2.3 状态矩阵（附件 §11.8 六场景 + 权限态扩展）— 空态面。
 * 冻结标识：`pw empty-state.spec.ts › P01 空态显示引导而非报错`（§2.3 行"空状态"）。
 *
 * 【口径】空状态 = 列表端点 200 且 data.length=0 ⇒ 引导文案 + 示例目标，
 * 与"加载失败"视觉可区分。
 * 【P2-14 整改（2026-12-04）】原为 test.fixme 占位；`agent_studio` 已重定向到已落位的
 * `/ai-workbench`，前提成立 ⇒ 改为真实执行（不再空占位）。
 *
 * 【凭据】只走 env（ECOS_USER/ECOS_PASS），禁明文。
 */

test.describe('§2.3 空态矩阵（P01 面，真实执行）', () => {
  test('P01 空态显示引导而非报错', async ({ page, context, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);
    await page.goto('/#/ai-workbench', { waitUntil: 'domcontentloaded' });

    // 构造空态：拦截 Mission/待办列表端点返回 200 + 空数组（§2.3 触发条件）。
    await page.route('**/api/v1/**', async (route) => {
      const res = await route.fetch().catch(() => null);
      if (!res) return route.continue();
      const ct = res.headers()['content-type'] || '';
      if (!ct.includes('json')) return route.fallback();
      const body = await res.json().catch(() => null);
      if (body && Array.isArray(body.data) && body.data.length > 0) {
        return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ...body, data: [] }) });
      }
      return route.fallback();
    });
    await page.reload({ waitUntil: 'domcontentloaded' });

    // 断言：出现引导性文案（zh/en 双匹配），且不出现错误态语。
    const guide = page
      .getByText(/创建第一个|示例目标|开始第一次|Create your first|example goal|Get started/i)
      .first();
    await expect(guide, '空态应显示引导文案 + 示例目标（§2.3）').toBeVisible({ timeout: 15_000 });
    await expect(
      page.getByText(/加载失败|请求失败|Failed to load|Something went wrong/i).first(),
      '空态不得显示为加载失败（视觉可区分）',
    ).toHaveCount(0);
    await expectNoErrorBoundary(page);
  });

  test('既有同族列表页空态不判为错误（回归护栏）', async ({ page, context, request }) => {
    // alerts-center 空队列面：落位已存在，保留为可先行子集（真跑由终验裁 任务 #122）。
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);
    await page.goto('/#/alerts-center', { waitUntil: 'domcontentloaded' });
    await expectNoErrorBoundary(page);
    await expect(
      page.getByText(/500|Internal Server Error|异常堆栈|at [A-Za-z.$]+\.[A-Za-z]+\(.*:\d+/).first(),
      '空/异常场景不得暴露堆栈（§2.3 失败面兜底）',
    ).toHaveCount(0);
  });
});
