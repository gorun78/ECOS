/**
 * 管线内置分组判据单测（2026-12-21 三轮）。
 *
 * 钉住两件事：
 *  1. `templateRef` 从接口行透传到 AIPLogicPipeline（`builtin/` 前缀 = 内置）；
 *  2. `fetchPipelineDefinitions` 合并详情腿时，详情缺 templateRef 不得抹掉列表腿的标记
 *     （否则分组在"详情接口旧版本"下静默失效）。
 *
 * @vitest-environment node
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { fetchPipelineDefinitions } from '../../pages/aiworkbench/api';

const LIST = [
  { id: 'p-builtin', name: '内置流', status: 'active', templateRef: 'builtin/intent/FORECAST' },
  { id: 'p-manual', name: '手工流', status: 'draft' },
];

function stubFetch(detailWithoutTemplateRef: boolean) {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    const u = String(url);
    const isDetail = /\/pipelines\/[^/?]+$/.test(u.split('?')[0]);
    const body = isDetail
      ? { code: 0, data: {
        ...LIST.find((r) => u.includes(r.id)),
        // 模拟旧/部分详情腿：开关决定详情是否带 templateRef
        ...(detailWithoutTemplateRef ? {} : { templateRef: LIST.find((r) => u.includes(r.id))?.templateRef }),
      } }
      : { code: 0, data: LIST };
    return {
      ok: true, status: 200,
      headers: { get: () => 'application/json' },
      json: async () => body,
      text: async () => JSON.stringify(body),
    } as unknown as Response;
  }) as unknown as typeof fetch);
}

describe('管线内置分组 — templateRef 真值链路', () => {
  beforeEach(() => { vi.restoreAllMocks(); });
  afterEach(() => { vi.unstubAllGlobals(); });

  it('列表行 templateRef 透传；无该键的行保持 undefined（不合成）', async () => {
    stubFetch(false);
    const rows = await fetchPipelineDefinitions();
    const builtin = rows.find((r) => r.id === 'p-builtin');
    const manual = rows.find((r) => r.id === 'p-manual');
    expect(builtin?.templateRef).toBe('builtin/intent/FORECAST');
    expect(manual?.templateRef).toBeUndefined();
    // 分组判据（与 PipelineListPanel 同口径）
    expect(builtin!.templateRef!.startsWith('builtin/')).toBe(true);
  });

  it('详情腿缺 templateRef 时回填列表腿的值（内置标记不被抹掉）', async () => {
    stubFetch(true);
    const rows = await fetchPipelineDefinitions();
    const builtin = rows.find((r) => r.id === 'p-builtin');
    expect(builtin?.templateRef, '详情缺键必须回填，否则分组静默失效').toBe('builtin/intent/FORECAST');
  });
});
