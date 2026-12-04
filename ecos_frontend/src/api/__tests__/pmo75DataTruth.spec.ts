/**
 * PMO-75 批3-T1/T2 回归：数据资产「推导值冒充真实指标」与 API 错误语义统一。
 *
 * 锁定点（修复前→修复后）：
 *  ① 真实资源分支 qualityScore 不再是 85+(i%15) 的推导值，而是 null + NOT_EVALUATED；
 *  ② 未知行数 rows 为 null，不再以 0 冒充「确实零行」；
 *  ③ mock 回退默认关闭（返回空数组），仅 VITE_DEMO=true 时启用；
 *  ④ createSyncTask / triggerSyncRun / fetchPipelineRunStatus / createPipeline / executePipeline
 *     失败一律向上抛出，不再 return null。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';

function mockFetchOnce(body: unknown, ok = true, status = 200) {
  (globalThis as any).fetch = vi.fn().mockResolvedValue({
    ok,
    status,
    json: async () => body,
    text: async () => JSON.stringify(body),
    headers: new Headers({ 'content-type': 'application/json' }),
  });
}

afterEach(() => {
  vi.restoreAllMocks();
  delete (import.meta as any).env?.VITE_DEMO;
});

describe('PMO-75 批3-T1 — fetchDatasets 不得用推导值冒充真实指标', () => {
  it('真实资源分支：qualityScore=null / NOT_EVALUATED，rows 未知为 null', async () => {
    const { fetchDatasets } = await import('../dataClient');
    // 第一次：数据源列表；第二次：资源列表（缺 rowCount → 未知）
    (globalThis as any).fetch = vi.fn()
      .mockResolvedValueOnce({
        ok: true, status: 200,
        json: async () => ({ data: [{ datasourceId: 'ds1', status: 'ACTIVE', createBy: 'alice' }] }),
        headers: new Headers({ 'content-type': 'application/json' }),
      })
      .mockResolvedValueOnce({
        ok: true, status: 200,
        json: async () => ({ data: [{ tableName: 't1', columnCount: 3 }] }),
        headers: new Headers({ 'content-type': 'application/json' }),
      });

    const assets = await fetchDatasets();
    expect(assets).toHaveLength(1);
    const a: any = assets[0];
    expect(a.qualityScore).toBeNull();
    expect(a.qualityState).toBe('NOT_EVALUATED');
    expect(a.rows).toBeNull();
    expect(a.owner).toBe('alice');
    expect(a.dataOrigin).toBe('real');
    // 不得出现旧推导值
    expect(a.qualityScore).not.toBe(85);
  });

  it('无数据源 + 未开 demo：返回空数组（不返回 mock 冒充真实数据）', async () => {
    const { fetchDatasets } = await import('../dataClient');
    mockFetchOnce({ data: [] });
    const assets = await fetchDatasets();
    expect(assets).toEqual([]);
  });
});

describe('PMO-75 批3-T2 — pipeline API 失败必须抛出，不得 return null', () => {
  it('createSyncTask 失败抛错', async () => {
    const { createSyncTask } = await import(
      '../../pages/data-workbench/api/pipeline'
    );
    mockFetchOnce({ code: 500, message: 'boom' }, false, 500);
    await expect(
      createSyncTask({ name: 'x', sourceConnectionId: 'c1' })
    ).rejects.toBeTruthy();
  });

  it('triggerSyncRun 失败抛错', async () => {
    const { triggerSyncRun } = await import(
      '../../pages/data-workbench/api/pipeline'
    );
    mockFetchOnce({ code: 500, message: 'boom' }, false, 500);
    await expect(triggerSyncRun('t1')).rejects.toBeTruthy();
  });

  it('fetchPipelineRunStatus 失败抛错', async () => {
    const { fetchPipelineRunStatus } = await import(
      '../../pages/data-workbench/api/pipeline'
    );
    mockFetchOnce({ code: 500, message: 'boom' }, false, 500);
    await expect(fetchPipelineRunStatus('r1')).rejects.toBeTruthy();
  });

  it('executePipeline 失败抛错', async () => {
    const { executePipeline } = await import(
      '../../pages/data-workbench/api/pipeline'
    );
    mockFetchOnce({ code: 500, message: 'boom' }, false, 500);
    await expect(executePipeline('p1')).rejects.toBeTruthy();
  });
});
