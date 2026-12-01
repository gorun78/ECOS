import { expect, test, type Locator, type Page } from '@playwright/test';
import { creds } from '../../helpers/ecos';

/**
 * Copilot 抽屉界面契约（2026-11-30 P0+P1 落地验收）。
 *
 * 判定口径全部来自方案文档 `docs/30-设计/ECOS-Copilot智能体交互界面优化方案-2026-11-30.md`
 * 第十节，逐条对应，不用「页面能打开」代替行为断言：
 *   - 对话框语义：role=dialog + aria-modal + aria-labelledby（旧实现三条皆无，V-COP-002 假绿根因）
 *   - Esc 关闭、Tab 焦点不逃出
 *   - 可拖宽手柄存在（桌面）；375px 全屏且无横向溢出
 *   - 输入区是多行 textarea（旧实现单行 input）
 *   - slash 本地指令：/new 清空会话、未知指令如实提示
 *   - 发送后必须落 agent 气泡，且失败时正文/错误/traceId 至少有一处可追溯
 *
 * 环境前提：gateway :8080 + 前端 :3000 同跑（`--project=app`）。
 * 后端安全服务不可用时 SSE 会回 error 帧（GUARDRAIL_FAIL_CLOSED / AI 限流），
 * 本用例不断言「必有 delta」，只断言「必须有可追溯的终态」——避免把环境缺陷误判成前端缺陷。
 */

async function login(page: Page): Promise<void> {
  const { username, password } = creds();
  await page.goto('/#/login');
  await page.locator('input[type="text"], input[name="username"]').first().fill(username);
  await page.locator('input[type="password"]').first().fill(password);
  await page.locator('button[type="submit"], button:has-text("登录")').first().click();
  await expect(page.locator('[data-testid="copilot-drawer"]')).toHaveCount(0);
  await page.waitForTimeout(2500);
}

async function openDrawer(page: Page): Promise<Locator> {
  const entry = page.locator('[aria-label*="copilot" i]').first();
  await entry.click();
  const drawer = page.locator('[data-testid="copilot-drawer"]');
  await expect(drawer).toBeVisible();
  return drawer;
}

test.describe('Copilot 抽屉界面契约', () => {
  test.setTimeout(120_000);

  test('C-UI-01 对话框语义齐备（role/aria-modal/aria-labelledby）', async ({ page }) => {
    await login(page);
    const drawer = await openDrawer(page);
    await expect(drawer).toHaveAttribute('role', 'dialog');
    await expect(drawer).toHaveAttribute('aria-modal', 'true');
    const labelledBy = await drawer.getAttribute('aria-labelledby');
    expect(labelledBy, 'aria-labelledby 必须指向标题元素').toBeTruthy();
    await expect(page.locator(`#${labelledBy}`)).toHaveCount(1);
    // 旧实现根节点带 select-none，阻断选词；改造后必须移除
    const cls = await drawer.getAttribute('class');
    expect(cls ?? '').not.toContain('select-none');
  });

  test('C-UI-02 Esc 关闭 + Tab 焦点不逃出', async ({ page }) => {
    await login(page);
    await openDrawer(page);

    // Tab 连续 20 次，焦点始终留在抽屉内（焦点陷阱）
    for (let i = 0; i < 20; i += 1) {
      await page.keyboard.press('Tab');
      const inside = await page.evaluate(() => {
        const root = document.querySelector('[data-testid="copilot-drawer"]');
        return !!root && root.contains(document.activeElement);
      });
      expect(inside, `第 ${i + 1} 次 Tab 后焦点逃出抽屉`).toBe(true);
    }

    await page.keyboard.press('Escape');
    await expect(page.locator('[data-testid="copilot-drawer"]')).toHaveCount(0);
  });

  test('C-UI-03 桌面可拖宽手柄存在；375px 全屏无横向溢出', async ({ page, browser }) => {
    await login(page);
    const drawer = await openDrawer(page);
    await expect(page.locator('[data-testid="copilot-resize-handle"]')).toHaveCount(1);
    const desktopWidth = await drawer.evaluate((el) => Math.round(el.getBoundingClientRect().width));
    expect(desktopWidth).toBeGreaterThanOrEqual(320);
    expect(desktopWidth).toBeLessThanOrEqual(720);

    // 移动端另开 context，避免视口切换影响已初始化的 useMediaQuery
    const mobile = await browser.newContext({ viewport: { width: 375, height: 812 } });
    const mp = await mobile.newPage();
    await login(mp);
    await openDrawer(mp);
    const geo = await mp.evaluate(() => {
      const el = document.querySelector('[data-testid="copilot-drawer"]') as HTMLElement | null;
      return {
        width: el ? Math.round(el.getBoundingClientRect().width) : 0,
        overflowX: document.documentElement.scrollWidth > window.innerWidth,
        handle: !!document.querySelector('[data-testid="copilot-resize-handle"]'),
      };
    });
    expect(geo.width, '375px 视口下抽屉应占满宽度').toBe(375);
    expect(geo.overflowX, '移动端不得出现横向滚动').toBe(false);
    expect(geo.handle, '移动端不渲染拖宽手柄').toBe(false);
    await mobile.close();
  });

  test('C-UI-04 输入区为多行 textarea，Shift+Enter 不发送', async ({ page }) => {
    await login(page);
    await openDrawer(page);
    const input = page.locator('[data-testid="copilot-input"]');
    await expect(input).toHaveCount(1);
    expect(await input.evaluate((el) => el.tagName)).toBe('TEXTAREA');

    await input.fill('第一行');
    await input.press('Shift+Enter');
    await input.type('第二行');
    const value = await input.inputValue();
    expect(value).toContain('\n');
    // Shift+Enter 不得触发发送
    await expect(page.locator('[data-testid="copilot-msg-user"]')).toHaveCount(0);
  });

  test('C-UI-05 发送后必须有可追溯终态（气泡 + traceId/错误至少一处）', async ({ page }) => {
    await login(page);
    await openDrawer(page);
    const input = page.locator('[data-testid="copilot-input"]');
    await input.fill('你好');
    await input.press('Enter');

    // 用户气泡立刻出现
    await expect(page.locator('[data-testid="copilot-msg-user"]')).toHaveCount(1, { timeout: 10_000 });
    // 承流终态必须落 agent 气泡（后端限流/护栏失败也应如实落错误），禁止永远悬在「运行中」
    await expect(page.locator('[data-testid="copilot-msg-agent"]').nth(1)).toBeVisible({ timeout: 60_000 });

    const listText = await page.locator('[data-testid="copilot-message-list"]').innerText();
    const traceable = /traceId/.test(listText) || /ECOS-|HTTP \d{3}|诊断码/.test(listText);
    const hasErrorBlock = (await page.locator('[data-testid="copilot-msg-error"]').count()) > 0;
    const hasAnswer = listText.replace(/\s+/g, '').length > 40;
    expect(traceable || hasErrorBlock || hasAnswer, '回复必须有可追溯信息（traceId / 错误码 / 正文）').toBe(true);
  });

  test('C-UI-06 slash 指令：/new 清空会话、未知指令如实提示', async ({ page }) => {
    await login(page);
    await openDrawer(page);
    const input = page.locator('[data-testid="copilot-input"]');

    // 先产生一次对话
    await input.fill('你好');
    await input.press('Enter');
    await expect(page.locator('[data-testid="copilot-msg-user"]')).toHaveCount(1, { timeout: 10_000 });
    await expect(page.locator('[data-testid="copilot-msg-agent"]').nth(1)).toBeVisible({ timeout: 60_000 });

    // /new 清空（只留欢迎语）
    await input.fill('/new');
    await input.press('Enter');
    await expect(page.locator('[data-testid="copilot-msg-user"]')).toHaveCount(0, { timeout: 10_000 });
    await expect(page.locator('[data-testid="copilot-msg-agent"]')).toHaveCount(1);

    // 未识别指令：必须如实提示，且不得把它当普通问题发给后端
    await input.fill('/nope');
    await input.press('Enter');
    await expect(page.locator('[data-testid="copilot-msg-agent"]')).toHaveCount(2, { timeout: 10_000 });
    const text = await page.locator('[data-testid="copilot-message-list"]').innerText();
    expect(text).toContain('未知指令');
  });

  test('C-UI-07 智能体选择为输入框旁下拉（不占顶部横条）', async ({ page }) => {
    await login(page);
    await openDrawer(page);

    const trigger = page.locator('[data-testid="copilot-agent-trigger"]');
    await expect(trigger).toHaveCount(1);
    await expect(trigger).toHaveAttribute('aria-haspopup', 'listbox');

    // 必须与输入框同处一个 form（即位于输入栏内，而非抽屉顶部横条）
    expect(
      await page.evaluate(() => {
        const t = document.querySelector('[data-testid="copilot-agent-trigger"]');
        const i = document.querySelector('[data-testid="copilot-input"]');
        return !!(t && i && t.closest('form') === i.closest('form'));
      }),
      '下拉按钮必须与输入框在同一输入栏内',
    ).toBe(true);

    // 收起态：列表不存在，且抽屉顶部不再有一排智能体按钮
    await expect(page.locator('[data-testid="copilot-agent-menu"]')).toHaveCount(0);
    const topRowButtons = await page.evaluate(() => {
      const drawer = document.querySelector('[data-testid="copilot-drawer"]');
      const list = document.querySelector('[data-testid="copilot-message-list"]');
      if (!drawer || !list) return -1;
      // 消息区之前的所有按钮里，统计「智能体」字样的按钮（下拉自身在消息区之后，不计入）
      // 消息区之前是否有「智能体」按钮（下拉触发按钮在输入栏，需排除自身）
      const trigger = document.querySelector('[data-testid="copilot-agent-trigger"]');
      return [...drawer.querySelectorAll<HTMLButtonElement>('button')].filter(
        (b) => !list.contains(b) && b !== trigger && !b.closest('form') && /智能体/.test(b.innerText || ''),
      ).length;
    });
    expect(topRowButtons, '抽屉顶部不应再有智能体横排按钮').toBe(0);

    // 展开：六个选项、aria-expanded 同步
    await trigger.click();
    const menu = page.locator('[data-testid="copilot-agent-menu"]');
    await expect(menu).toBeVisible();
    await expect(trigger).toHaveAttribute('aria-expanded', 'true');
    await expect(menu.locator('[role="option"]')).toHaveCount(6);

    // 选择后：菜单收起、触发按钮文案变为所选智能体
    const second = menu.locator('[role="option"]').nth(1);
    const secondName = (await second.innerText()).trim().split('\n')[0].trim();
    await second.click();
    await expect(menu).toHaveCount(0);
    await expect(trigger).toContainText(secondName);
    await expect(trigger).toHaveAttribute('aria-expanded', 'false');

    // Esc 收起菜单且不关闭抽屉
    await trigger.click();
    await expect(menu).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(menu).toHaveCount(0);
    await expect(page.locator('[data-testid="copilot-drawer"]')).toBeVisible();
  });
});
