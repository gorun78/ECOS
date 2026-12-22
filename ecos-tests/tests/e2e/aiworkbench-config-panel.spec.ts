import { test, expect } from '@playwright/test';
import { loginAsAdmin, injectAuth, watchPageHealth } from '../helpers/ecos';

/**
 * 2026-12-21 属性面板重构批活体验收：
 * ①LLM 节点属性面板按 nodeSchema 分组渲染（基础/输入/高级三段，后两段默认折叠，展开后新字段可见）；
 * ②condition 节点三段式构造器（键/操作符/值）生成可被后端解析的 conditionExpr。
 * 备注：分组只在有字段时渲染 —— condition 的全字段都在基础组，故其抽屉只出现「基础」。
 * 前置：列表里至少有一条逻辑流（用例先通过 API 建一条空图，选中即可渲染画布）。
 */
test.describe('属性面板重构批', () => {
  test('LLM 三段分组 + 高级字段可展开', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);

    const uniqueName = `E2E-CfgPanelLlm-${Date.now()}`;
    const created = await request.post('/api/v1/aip/pipelines', {
      headers: { Authorization: `Bearer ${token}` },
      data: { name: uniqueName, description: 'e2e 属性面板', steps: { blocks: [] } },
    });
    expect(created.ok()).toBeTruthy();

    await page.goto('/#/ai-workbench');
    await expect(page.getByText(/AI 工作台|AI Workbench/).first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: /逻辑编排 逻辑编排画布|逻辑编排画布/ }).first().click();
    await page.getByText(uniqueName).first().click();

    const addLlm = page.getByRole('button', { name: 'LLM', exact: true }).first();
    await expect(addLlm).toBeVisible({ timeout: 20_000 });
    await addLlm.click();

    const llmNode = page.locator('.react-flow__node-llm').first();
    await expect(llmNode).toBeVisible({ timeout: 15_000 });
    await llmNode.dblclick();

    await expect(page.getByText(/节点配置/).first()).toBeVisible({ timeout: 15_000 });
    // 三段分组齐在（LLM 三组都有字段）
    await expect(page.getByText('基础', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('输入', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('高级', { exact: true }).first()).toBeVisible();
    // 高级默认折叠：温度隐藏；展开后出现
    await expect(page.getByText('温度').first()).toBeHidden();
    await page.getByText('高级', { exact: true }).first().click();
    await expect(page.getByText('温度').first()).toBeVisible({ timeout: 10_000 });
    await expect(page.getByText('最大 Token').first()).toBeVisible({ timeout: 10_000 });
  });

  test('condition 构造器生成 $.key op value', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    await injectAuth(context, token);
    watchPageHealth(page);

    const uniqueName = `E2E-CfgPanelCond-${Date.now()}`;
    const created = await request.post('/api/v1/aip/pipelines', {
      headers: { Authorization: `Bearer ${token}` },
      data: { name: uniqueName, description: 'e2e 属性面板', steps: { blocks: [] } },
    });
    expect(created.ok()).toBeTruthy();

    await page.goto('/#/ai-workbench');
    await expect(page.getByText(/AI 工作台|AI Workbench/).first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole('button', { name: /逻辑编排 逻辑编排画布|逻辑编排画布/ }).first().click();
    await page.getByText(uniqueName).first().click();

    // palette 容器内的按钮（「条件」二字在别处也可能出现，必须限定作用域）
    const palette = page.locator('.react-flow__panel');
    const addCondition = palette.getByRole('button', { name: '条件', exact: true }).first();
    await expect(addCondition).toBeVisible({ timeout: 20_000 });
    await addCondition.click();
    const condNode = page.locator('.react-flow__node-condition').first();
    // toast 可能被裁切不参与可见性判定，以节点本体出现为准（React Flow 节点类名由自定义 nodeTypes 决定）
    await expect(condNode).toBeVisible({ timeout: 20_000 });
    await condNode.dblclick();

    await expect(page.getByText(/节点配置/).first()).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('基础', { exact: true }).first()).toBeVisible();

    // 三段式构造器
    const keyInput = page.getByLabel(/取值键/);
    await expect(keyInput).toBeVisible({ timeout: 15_000 });
    await keyInput.fill('status');
    await page.getByLabel(/操作符/).selectOption('==');
    await page.getByLabel(/比较值/).fill('ok');

    // 表达式同步生成
    const rawExpr = page.getByLabel(/^条件表达式/).first();
    await expect(rawExpr).toHaveValue(/\$\.status == "ok"/, { timeout: 10_000 });
  });
});
