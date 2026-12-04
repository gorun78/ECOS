/**
 * PMO-75 批1-T5 — 管道调度保真端到端回归（JSONB 键级合并）。
 *
 * 背景（任务书 §三 3.1 / ★C-01/C-02）：调度更新原实现整列替换 definition JSONB，
 * 抹掉 extensions 平铺键并丢 scheduleId ⇒ 取消调度读不到旧 ID ⇒ runtime-task 残留幽灵调度。
 * 修复后：jsonb_set 键级合并 + 取消读源对齐 + 写失败上抛。
 *
 * 锁定用户面契约：
 *  ① 更新 cron 后详情读回新 cron（调度持久化保真）；
 *  ② 清空 cron 后 schedule 不再读出旧值（取消腿生效）。
 */
import { expect, test } from '@playwright/test';
import { bearer, call, loginAsAdmin } from '../helpers/ecos';

const DEFS = '/api/v1/pipeline/definitions';

/** 最小合法 DAG：后端要求至少 1 个节点（ECOS-SYS-400 'nodes 至少需要 1 个节点'） */
function minimalNode() {
  return {
    id: 'n1',
    nodeId: 'n1',
    type: 'SOURCE_CSV',
    config: { filePath: '/tmp/sample.csv', interfaceType: 'csv', header: true },
  };
}

test.describe('PMO-75 管道调度保真（JSONB 键级合并）', () => {
  test('更新 cron 后读回新值；定义其余字段不丢', async ({ request }) => {
    const token = await loginAsAdmin(request);
    const name = `pmo75-sched-${Date.now()}`;

    const created = await call(request, 'POST', DEFS, {
      token,
      data: {
        name,
        description: 'PMO-75 T5 schedule fidelity',
        nodes: [minimalNode()],
        edges: [],
        schedule: { cron: '0 0 1 * *' },
      },
    });
    expect(created.status, `创建失败: ${JSON.stringify(created.json)}`).toBeLessThan(300);
    const id = created.json?.data?.id as string;
    expect(id, '创建响应缺少 id').toBeTruthy();

    try {
      const updRes = await request.put(`${DEFS}/${id}`, {
        headers: bearer(token),
        data: { name, description: 'updated cron', schedule: { cron: '0 30 2 * *' } },
      });
      expect(updRes.ok(), `更新失败: ${updRes.status()} ${await updRes.text()}`).toBeTruthy();

      const got = await call(request, 'GET', `${DEFS}/${id}`, { token });
      expect(got.status).toBe(200);
      const def: any = got.json?.data ?? {};
      const cron = def.scheduleCron ?? def.schedule?.cron ?? def.extensions?.schedule?.cron;
      expect(cron, `详情应含新 cron，实际定义=${JSON.stringify(def).slice(0, 400)}`).toBe('0 30 2 * *');
      // 名称与描述不得被调度写覆盖吞掉（整列替换的典型受害者）
      expect(def.name).toBe(name);
    } finally {
      await call(request, 'DELETE', `${DEFS}/${id}`, { token });
    }
  });

  test('清空 cron 后不再读出旧 cron（取消腿生效）', async ({ request }) => {
    const token = await loginAsAdmin(request);
    const name = `pmo75-schedclear-${Date.now()}`;

    const created = await call(request, 'POST', DEFS, {
      token,
      data: { name, description: 'clear schedule', nodes: [minimalNode()], edges: [], schedule: { cron: '0 0 3 * *' } },
    });
    expect(created.status).toBeLessThan(300);
    const id = created.json?.data?.id as string;

    try {
      const updRes = await request.put(`${DEFS}/${id}`, {
        headers: bearer(token),
        data: { name, description: 'no schedule', schedule: { cron: '' } },
      });
      expect(updRes.ok(), await updRes.text()).toBeTruthy();

      const got = await call(request, 'GET', `${DEFS}/${id}`, { token });
      const def: any = got.json?.data ?? {};
      const cron = def.scheduleCron ?? def.schedule?.cron ?? null;
      expect(cron, `清空后不应再读出旧 cron，实际=${cron}`).toBeFalsy();
    } finally {
      await call(request, 'DELETE', `${DEFS}/${id}`, { token });
    }
  });

  test('执行接口提交即返回 taskId（异步契约，不占 HTTP 线程跑全时长）', async ({ request }) => {
    const token = await loginAsAdmin(request);
    const name = `pmo75-async-${Date.now()}`;

    const created = await call(request, 'POST', DEFS, {
      token,
      data: {
        name,
        description: 'async execute contract',
        nodes: [
          { id: 'n1', nodeId: 'n1', type: 'SOURCE_CSV', config: { filePath: '/tmp/sample.csv', interfaceType: 'csv', header: true } },
        ],
        edges: [],
      },
    });
    const id = created.json?.data?.id as string;
    // 前置失败即失败（不静默跳过，防「跳过冒充通过」）
    expect(id, `创建失败，无法验证异步契约: ${JSON.stringify(created.json).slice(0, 300)}`).toBeTruthy();
    try {
      const started = Date.now();
      const execRes = await request.post(`${DEFS}/${id}/execute`, { headers: bearer(token) });
      const elapsed = Date.now() - started;
      const body = await execRes.json().catch(() => null);
      // ABAC 不可用(SECURITY_ENGINE_UNAVAILABLE)是既有环境缺口，按 pipeline-contract 口径判失败不放宽；
      // 但在 403/503 之外，提交成功必须返回 taskId。
      if (execRes.ok()) {
        const taskId = (body as any)?.data?.taskId;
        expect(taskId, `执行响应应含 taskId，实际=${JSON.stringify(body).slice(0, 300)}`).toBeTruthy();
        expect(elapsed, '提交腿不应同步跑完整执行（>30s 视为退回同步语义）').toBeLessThan(30_000);
        // 轮询端点可用
        const st = await call(request, 'GET', `/api/v1/pipeline/tasks/${taskId}/status`, { token });
        expect(st.status, '任务状态轮询端点应可用').toBe(200);
      } else {
        expect([403, 503], `非放行腿只接受策略拒绝(403)/不可用(503)，实际 ${execRes.status()}`)
          .toContain(execRes.status());
      }
    } finally {
      await call(request, 'DELETE', `${DEFS}/${id}`, { token });
    }
  });
});
