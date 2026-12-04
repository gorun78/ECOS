/**
 * assetRegistry.test.ts — TASK-004/012 前端契约。
 * 断言：单源基址、检索参数、血缘登记请求体、影响分析 maxDepth 传递；
 * 全部请求经 kbFetchData（5xx 抛 KbApiError，UI 显式错误态由面板承接）。
 */
// @vitest-environment node
import { describe, it, expect, vi, beforeEach } from 'vitest';

const mockKbFetch = vi.fn();
vi.mock('../kbFetch', () => ({
  kbFetchData: (...args: unknown[]) => mockKbFetch(...args),
}));

import { fetchAssets, fetchAsset, registerAsset, linkAsset, fetchImpact, fetchLifecycle, fetchAssetsBySource } from '../assetRegistry';

beforeEach(() => mockKbFetch.mockReset().mockResolvedValue([]));

describe('assetRegistry 前端契约（TASK-004/012）', () => {
  it('TASK-010 按来源反查：by-source URL + sourceType/sourceId 编码', async () => {
    await fetchAssetsBySource('DOCUMENT', 'doc 1');
    const url = String(mockKbFetch.mock.calls[0][0]);
    expect(url).toContain('/registry/assets/by-source?');
    expect(url).toContain('sourceType=DOCUMENT');
    expect(url).toContain('sourceId=doc+1');
  });
  it('资产检索 URL：基址单源 + 类型/域/分页参数', async () => {
    await fetchAssets({ assetType: 'RULE', domain: 'sales', pageNum: 2, pageSize: 50 });
    const url = String(mockKbFetch.mock.calls[0][0]);
    expect(url).toContain('/api/v1/knowledge/registry/assets');
    expect(url).toContain('assetType=RULE');
    expect(url).toContain('domain=sales');
    expect(url).toContain('pageNum=2');
    expect(url).toContain('pageSize=50');
  });

  it('详情 URL：assetId 编码防注入', async () => {
    await fetchAsset('a/b');
    expect(String(mockKbFetch.mock.calls[0][0])).toContain('/assets/a%2Fb');
  });

  it('注册：POST + JSON 请求体', async () => {
    await registerAsset({ assetType: 'DOCUMENT', assetName: '合同A', domain: 'legal' });
    const [url, init] = mockKbFetch.mock.calls[0];
    expect(String(url)).toContain('/registry/assets');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body)).toMatchObject({ assetType: 'DOCUMENT', assetName: '合同A' });
  });

  it('血缘登记：downstreamId + relationType 落请求体', async () => {
    await linkAsset('ka-1', 'ka-2', 'DERIVED_FROM');
    const [url, init] = mockKbFetch.mock.calls[0];
    expect(String(url)).toContain('/assets/ka-1/links');
    expect(JSON.parse(init.body)).toEqual({ downstreamId: 'ka-2', relationType: 'DERIVED_FROM' });
  });

  it('影响分析：maxDepth 透传（默认 3）', async () => {
    await fetchImpact('ka-1');
    expect(String(mockKbFetch.mock.calls[0][0])).toContain('/assets/ka-1/impact?maxDepth=3');
    await fetchImpact('ka-1', 5);
    expect(String(mockKbFetch.mock.calls[1][0])).toContain('maxDepth=5');
  });

  it('生命周期：事件流 + 历史版本端点，limit 透传（TASK-005）', async () => {
    await fetchLifecycle('ka-1');
    expect(String(mockKbFetch.mock.calls[0][0])).toContain('/assets/ka-1/lifecycle?limit=50');
    await fetchLifecycle('ka-1', 10);
    expect(String(mockKbFetch.mock.calls[1][0])).toContain('lifecycle?limit=10');
  });
});
