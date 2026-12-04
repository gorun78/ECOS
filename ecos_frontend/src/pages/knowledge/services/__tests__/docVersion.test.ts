/**
 * docVersion.test.ts — TASK-006 前端契约（文档版本生命周期）。
 * URL / 方法 / 请求体 / limit 透传全部真实断言；调用面与 UI 共用同一函数。
 */
// @vitest-environment node
import { describe, it, expect, vi, beforeEach } from 'vitest';

const mockFetch = vi.fn();
vi.mock('../../../../api', () => ({
  apiFetchData: (...args: unknown[]) => mockFetch(...args),
}));

import { fetchDocVersions, registerDocVersion, fetchStaleEmbeddings } from '../extract';

beforeEach(() => mockFetch.mockReset().mockResolvedValue([]));

describe('TASK-006 文档版本前端契约', () => {
  it('版本列表：真实端点 + limit', async () => {
    await fetchDocVersions('doc-1', 5);
    const url = String(mockFetch.mock.calls[0][0]);
    expect(url).toContain('/v1/knowledge/docs/doc-1/versions?limit=5');
  });

  it('登记版本：POST + JSON 请求体（含 contentHash/operator）', async () => {
    await registerDocVersion('doc/1', { contentHash: 'h-2', operator: 'admin', originalFileName: 'a.pdf' });
    const [url, init] = mockFetch.mock.calls[0];
    expect(String(url)).toContain('/docs/doc%2F1/versions');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body)).toMatchObject({ contentHash: 'h-2', operator: 'admin' });
  });

  it('失效向量：真实端点（docId 编码）', async () => {
    await fetchStaleEmbeddings('doc 1');
    expect(String(mockFetch.mock.calls[0][0])).toContain('/docs/doc%201/stale-embeddings');
  });
});
