/**
 * PMO-75 批3-T3 — 数据工作台主 Tab 统一进 URL（?tab=）的浏览器面回归。
 *
 * 锁定点：
 *  ① 深链接 `#/data-workbench?tab=health` 直接落到健康检查页（刷新可恢复）；
 *  ② 点击侧边栏切换 Tab 后 URL 同步 ?tab=；
 *  ③ 浏览器后退回到上一个 Tab（URL 与视图同步）。
 */
import { expect, test } from '@playwright/test';
import { injectAuth, loginAsAdmin } from '../helpers/ecos';

test.describe('PMO-75 数据工作台 Tab 深链接', () => {
  test('?tab= 深链接、切换写回、后退恢复', async ({ page, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(page.context(), token);

    // ① 深链接直达数据质量（health）Tab
    await page.goto('/#/data-workbench?tab=health');
    await expect(page).toHaveURL(/tab=health/);
    // 文案单源：dw.tab.health = 「数据质量」/「Data Quality」
    const healthBtn = page.getByRole('button', { name: /数据质量|Data Quality/i }).first();
    await expect(healthBtn).toBeVisible({ timeout: 15_000 });

    // ② 侧栏切到血缘 Tab → URL 同步（push，产生历史项）
    // 「数据血缘」在顶部全局导航菜单也有同名按钮（会跳路由丢 query），限定侧栏容器内点。
    const sidebar = page.locator('div[class*="md:w-52"]').first();
    const lineageBtn = sidebar.getByRole('button', { name: /数据血缘|Lineage/i }).first();
    await expect(lineageBtn).toBeVisible({ timeout: 10_000 });
    await lineageBtn.click();
    await expect(page).toHaveURL(/tab=lineage/, { timeout: 10_000 });

    // ③ 后退 → 恢复到上一个 Tab（health）
    await page.goBack();
    await expect(page).toHaveURL(/tab=health/, { timeout: 10_000 });
  });

  test('刷新后保持当前 Tab（不再是回退到默认连接页）', async ({ page, request }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(page.context(), token);

    await page.goto('/#/data-workbench?tab=data-assets');
    await expect(page).toHaveURL(/tab=data-assets/);
    await page.reload();
    await expect(page).toHaveURL(/tab=data-assets/, { timeout: 15_000 });
  });
});
