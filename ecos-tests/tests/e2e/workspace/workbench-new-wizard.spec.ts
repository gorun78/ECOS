import { expect, request as playwrightRequest, test } from '@playwright/test';
import { expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../../helpers/ecos';

/**
 * 新建场景四步向导 E2E（2026-12-11 批）。
 *
 * <p>覆盖：L1 入口跳转整页向导 → 第 1 步创建 DRAFT → 第 2 步四类知识区可见 →
 * 第 3 步心智模型卡片与流程/参数区 → 第 4 步概览 + 上下文面板。真栈前提：
 * gateway:8080 + workspace:18090 + 前端:3000（栈不可达时登录失败即红，不静默 skip）。</p>
 */

test.describe('workbench 新建场景四步向导', () => {
  // 本 spec 各用例走真实 POST 创建 DRAFT，无 UI 删除入口；统一在收尾按前缀逻辑删除，防积存量
  test.afterAll(async () => {
    const req = await playwrightRequest.newContext();
    try {
      const lr = await req.post('http://127.0.0.1:8080/api/v1/auth/login', {
        data: { username: 'admin', password: 'admin123' },
      });
      const tok = (await lr.json())?.data?.accessToken;
      if (!tok) return;
      const H = { Authorization: `Bearer ${tok}` };
      const resp = await req.get('http://127.0.0.1:8080/api/v1/workspace/scenarios?pageSize=200', { headers: H });
      const payload = (await resp.json())?.data;
      const list = Array.isArray(payload) ? payload : payload?.items ?? [];
      for (const s of list.filter((x: { name?: string }) => /^E2E-WIZARD-/.test(x.name ?? ''))) {
        await req.delete(`http://127.0.0.1:8080/api/v1/workspace/scenarios/${s.id}`, { headers: H }).catch(() => undefined);
      }
    } finally {
      await req.dispose();
    }
  });

  test('L1 新建入口跳转到 /workbench/new 整页向导（不再弹模态）', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);

    await page.goto('/#/workbench');
    await page.getByRole('button', { name: /新建场景|New Scenario/i }).click();
    await expect(page).toHaveURL(/#\/workbench\/new/);
    await expect(page.getByTestId('scenario-wizard')).toBeVisible();
    await expectNoErrorBoundary(page);
  });

  test('四步骨架：步骤条、第 1 步表单、下一步禁用态', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/new');

    await expect(page.getByTestId('wizard-step-basic')).toBeVisible();
    await expect(page.getByTestId('wizard-name')).toBeVisible();
    // 名称空 ⇒ 下一步禁用（真实约束，不是假可用）
    const next = page.getByRole('button', { name: /下一步|Next/i });
    await expect(next).toBeDisabled();
    // 填名后可点
    const scenarioName = `E2E-WIZARD-${Date.now()}`;
    await page.getByTestId('wizard-name').fill(scenarioName);
    await expect(next).toBeEnabled();
  });

  test('第 1 步创建 DRAFT 后进入知识库步骤：四类知识区全部渲染（文档条目在、向量库入口已下线）', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/new');

    await page.getByTestId('wizard-name').fill(`E2E-WIZARD-KB-${Date.now()}`);
    await page.getByRole('button', { name: /下一步|Next/i }).click();

    // 创建走真实 POST 后进入第 2 步
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByTestId('wizard-kb-objectTypes')).toBeVisible();
    await expect(page.getByTestId('wizard-kb-knowledgeArticles')).toBeVisible();
    await expect(page.getByTestId('wizard-kb-ruleSets')).toBeVisible();
    await expect(page.getByTestId('wizard-kb-cognitiveAssets')).toBeVisible();
    // 向量库（文档知识库）是文档知识的呈现形态，用户入口只有文档条目 ⇒ 该卡已下线，反向锁定
    await expect(page.getByTestId('wizard-kb-knowledgeBases')).toHaveCount(0);
    await expectNoErrorBoundary(page);
  });

  test('第 3 步心智模型：目录加载后可选且展示流程/参数区', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/new');

    await page.getByTestId('wizard-name').fill(`E2E-WIZARD-MM-${Date.now()}`);
    await page.getByRole('button', { name: /下一步|Next/i }).click();
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 15_000 });
    await page.getByRole('button', { name: /下一步|Next/i }).click();

    await expect(page.getByTestId('wizard-step-model')).toBeVisible({ timeout: 15_000 });
    // 真栈有 5 个内置心智模型：点第一个已接线卡片
    const firstCard = page.getByRole('radio').first();
    await expect(firstCard).toBeVisible({ timeout: 15_000 });
    await firstCard.click();
    await expect(page.getByTestId('wizard-run-params')).toBeVisible();
  });

  test('四步走通：概览 → 上下文预加载 → 真实 digest 呈现', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/new');

    await page.getByTestId('wizard-name').fill(`E2E-WIZARD-FULL-${Date.now()}`);
    await page.getByRole('button', { name: /下一步|Next/i }).click();
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 15_000 });

    // 第 2 步：不选绑定也可保存（如实空源语义）
    await page.getByRole('button', { name: /下一步|Next/i }).click();
    await expect(page.getByTestId('wizard-step-model')).toBeVisible({ timeout: 15_000 });

    // 第 3 步：选第一个已接线心智模型（真栈 5 个内置模型）
    await page.getByRole('radio').first().click();
    await expect(page.getByTestId('wizard-run-params')).toBeVisible();
    await page.getByRole('button', { name: /新增参数|Add parameter/i }).click();
    await page.getByPlaceholder(/参数名|Name/i).fill('year');
    await page.getByPlaceholder(/参数值|Value/i).fill('2027');

    await page.getByRole('button', { name: /下一步|Next/i }).click();
    await expect(page.getByTestId('wizard-step-overview')).toBeVisible({ timeout: 15_000 });

    // 第 4 步：真实 prewarm（后端在有/无绑定场景均能构建），digest 必须来自服务端
    // 注意：预加载完成提示与 digest 行各含 sha256，取 first 避免 strict mode 歧义
    await page.getByRole('button', { name: /运行前预加载|Preload/i }).click();
    await expect(page.getByText(/sha256:/).first()).toBeVisible({ timeout: 20_000 });
    // 来源徽标来自 resolve 真实返回（CACHE/SNAPSHOT/LIVE 之一）
    await expect(page.getByText(/CACHE|SNAPSHOT|LIVE/).first()).toBeVisible({ timeout: 20_000 });
  });

  test('离开确认：已创建草稿时取消给出如实提示', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    await page.goto('/#/workbench/new');

    await page.getByTestId('wizard-name').fill(`E2E-WIZARD-LEAVE-${Date.now()}`);
    await page.getByRole('button', { name: /下一步|Next/i }).click();
    await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 15_000 });

    let dialogMessage = '';
    page.once('dialog', async (d) => {
      dialogMessage = d.message();
      await d.dismiss();
    });
    await page.getByRole('button', { name: /取消|Cancel/i }).click();
    // 提示必须如实说明「草稿已创建，可续编」，而不是假装没发生
    expect(dialogMessage).toMatch(/DRAFT|草稿/);
    // 取消被否 ⇒ 仍停留在向导
    await expect(page.getByTestId('scenario-wizard')).toBeVisible();
  });
});
