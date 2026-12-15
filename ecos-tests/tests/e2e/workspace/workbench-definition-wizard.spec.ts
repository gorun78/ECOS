import { expect, test } from '@playwright/test';
import { expectNoErrorBoundary, injectAuth, loginAsAdmin, watchPageHealth } from '../../helpers/ecos';

/**
 * 场景定义页四步向导 E2E（2026-12-12 批）。
 *
 * <p>API 自建场景并预置草稿（含绑定 + contextConfig.runParams），验证编辑态回填：
 * 第 1 步名称/成功标准 → 第 2 步已绑资产 → 第 3 步模型与参数回显 → 第 4 步概览/版本/发布；
 * 保存与发布均断言真实 HTTP 200，结束后删除自建场景（不污染列表）。</p>
 */

const API = 'http://127.0.0.1:8080/api/v1';

async function createScenarioWithDraft(request: import('@playwright/test').APIRequestContext, token: string) {
  const H = { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` };
  const name = `E2E-DEFWIZ-${Date.now()}`;
  const created = await (await request.post(`${API}/workspace/scenarios`, { headers: H, data: { name } })).json();
  const id: string = created?.data?.id;
  expect(id, '创建场景须返回真实 id').toBeTruthy();
  const saved = await request.put(`${API}/workspace/scenarios/${id}/definition`, {
    headers: H,
    data: {
      name,
      description: '定义向导 E2E',
      successCriteria: ['标准一', '标准二'],
      bindings: [{ bindingType: 'OBJECT_TYPE', targetRef: 'ent001', targetId: 'ent001' }],
      contextConfig: {
        executor: { type: 'MENTAL_MODEL', code: 'FIRST_PRINCIPLES' },
        runParams: { year: { value: '2027', description: '核算年度' } },
      },
    },
  });
  expect(saved.status(), '预置草稿须成功').toBe(200);
  return { id, name };
}

test.describe('workbench 定义页四步向导', () => {
  test('编辑态回填 + 四步走通 + 保存/发布 200', async ({ page, request, context }) => {
    test.setTimeout(180_000);
    const token = await loginAsAdmin(request);
    const { id, name } = await createScenarioWithDraft(request, token);
    await injectAuth(context, token);
    watchPageHealth(page);

    try {
      await page.goto(`/#/workbench/${id}?tab=definition`);

      // 标题与第 1 步回填
      await expect(page.getByRole('heading', { name: /场景定义|Scenario Definition/i })).toBeVisible({ timeout: 20_000 });
      const nameInput = page.getByTestId('wizard-name');
      await expect(nameInput).toHaveValue(name, { timeout: 20_000 });
      await expect(page.getByTestId('wizard-criteria')).toHaveValue(/标准一/);
      await expect(page.getByTestId('wizard-criteria')).toHaveValue(/标准二/);
      await expectNoErrorBoundary(page);

      // 第 2 步：四类知识区（不含向量库入口）+ 已绑定资产可见
      await page.getByRole('button', { name: /下一步|Next/i }).click();
      await expect(page.getByTestId('wizard-step-knowledge')).toBeVisible({ timeout: 20_000 });
      await expect(page.getByTestId('wizard-kb-objectTypes')).toBeVisible();
      await expect(page.getByTestId('wizard-kb-knowledgeArticles')).toBeVisible();
      await expect(page.getByTestId('wizard-kb-ruleSets')).toBeVisible();
      await expect(page.getByTestId('wizard-kb-cognitiveAssets')).toBeVisible();
      // 向量库（文档知识库）入口已下线；历史 KNOWLEDGE_BASE 绑定不显示但保存全量回传
      await expect(page.getByTestId('wizard-kb-knowledgeBases')).toHaveCount(0);

      // 第 3 步：模型已选中（回填 code 命中目录）+ 参数回显
      await page.getByRole('button', { name: /下一步|Next/i }).click();
      await expect(page.getByTestId('wizard-step-model')).toBeVisible({ timeout: 20_000 });
      await expect(page.getByRole('radio', { checked: true })).toBeVisible({ timeout: 20_000 });
      await expect(page.getByTestId('wizard-run-params')).toBeVisible();
      await expect(page.getByPlaceholder(/参数名|Name/i).first()).toHaveValue('year');

      // 第 4 步：概览 + 版本 + 发布定义按钮可见
      await page.getByRole('button', { name: /下一步|Next/i }).click();
      await expect(page.getByTestId('wizard-step-publish')).toBeVisible({ timeout: 20_000 });
      await expect(page.getByTestId('def-versions')).toBeVisible();
      const publishBtn = page.getByRole('button', { name: /发布定义/ });
      await expect(publishBtn).toBeVisible();

      // 保存：真实 PUT 200
      await expect(page.getByRole('button', { name: '保存', exact: true })).toBeVisible();
      const [saveResp] = await Promise.all([
        page.waitForResponse((r) => /\/definition$/.test(r.url()) && r.request().method() === 'PUT', { timeout: 30_000 }),
        page.getByRole('button', { name: '保存', exact: true }).click(),
      ]);
      expect(saveResp.status(), '保存须返回 200').toBe(200);

      // 发布：真实 POST 200
      const [pubResp] = await Promise.all([
        page.waitForResponse((r) => /\/publish$/.test(r.url()), { timeout: 40_000 }),
        publishBtn.click(),
      ]);
      expect(pubResp.status(), '发布须返回 200').toBe(200);
      await expectNoErrorBoundary(page);
    } finally {
      await request.delete(`${API}/workspace/scenarios/${id}`, {
        headers: { Authorization: `Bearer ${token}` },
      }).catch(() => undefined);
    }
  });

  test('无定义草稿的场景：编辑向导渲染标题与骨架，名称回填', async ({ page, request, context }) => {
    const token = await loginAsAdmin(request);
    const H = { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` };
    const name = `E2E-DEFWIZ-EMPTY-${Date.now()}`;
    const created = await (await request.post(`${API}/workspace/scenarios`, { headers: H, data: { name } })).json();
    const id: string = created?.data?.id;
    expect(id, '创建场景须返回真实 id').toBeTruthy();
    await injectAuth(context, token);
    watchPageHealth(page);
    try {
      // 场景存在但从未保存过定义（versions 为空）——定义页必须照常渲染四步骨架
      await page.goto(`/#/workbench/${id}?tab=definition`);
      await expect(page.getByRole('heading', { name: /场景定义|Scenario Definition/i })).toBeVisible({ timeout: 20_000 });
      await expect(page.getByTestId('scenario-wizard')).toBeVisible();
      await expect(page.getByTestId('wizard-name')).toHaveValue(name, { timeout: 20_000 });
      await expectNoErrorBoundary(page);
    } finally {
      await request.delete(`${API}/workspace/scenarios/${id}`, {
        headers: { Authorization: `Bearer ${token}` },
      }).catch(() => undefined);
    }
  });
});
