/**
 * ingestDocuments.test.ts — 文档管理修复批契约（2026-12-21）。
 *
 * 背景：WikiPage 左栏原读 nav/products（knowledge_article），与上传写入的 kb_doc
 * 是两张未汇合的表；docs/ingest 恒回 HTTP 200 而失败在信封 code<0，只看 res.ok
 * 会把失败当成功。两处都在本测试锁定。
 */
// @vitest-environment node
import { describe, it, expect, vi, beforeEach } from 'vitest';

const mockFetch = vi.fn();
vi.mock('../../../../api', () => ({
  apiFetchData: (...args: unknown[]) => mockFetch(...args),
}));

const mockRawFetch = vi.fn();
vi.mock('../../../../services/httpClient', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../../../services/httpClient')>();
  return {
    ...actual,
    rawAuthedUrlFetch: (...args: unknown[]) => mockRawFetch(...args),
  };
});

import { fetchIngestDocuments, ingestDocument } from '../extract';

beforeEach(() => {
  mockFetch.mockReset();
  mockRawFetch.mockReset();
});

describe('文档管理修复批（kb_doc 同源 + 信封校验）', () => {
  it('fetchIngestDocuments 打 /ingest/documents 分页端点并保留行', async () => {
    mockFetch.mockResolvedValue({
      items: [
        { docId: 'd-1', originalFileName: 'a.md', parseStatus: 'done' },
        { docId: '', originalFileName: 'broken' },
        null,
      ],
      total: 3,
    });
    const res = await fetchIngestDocuments(2, 50);
    const url = String(mockFetch.mock.calls[0][0]);
    expect(url).toContain('/v1/knowledge/ingest/documents?page=2&size=50');
    expect(res.items.map((r) => r.docId)).toEqual(['d-1']);
    expect(res.total).toBe(3);
  });

  it('docs/ingest 信封 code<0 ⇒ 抛错并携带后端 message（禁当成功）', async () => {
    mockRawFetch.mockResolvedValue({
      ok: true,
      json: async () => ({ code: -1, success: false, message: '上传文件类型不在白名单' }),
    });
    const file = new File(['x'], 'a.bin', { type: 'application/octet-stream' });
    await expect(ingestDocument(file)).rejects.toThrow('上传文件类型不在白名单');
  });

  it('docs/ingest 成功信封 ⇒ 返回 data', async () => {
    mockRawFetch.mockResolvedValue({
      ok: true,
      json: async () => ({ code: 0, success: true, data: { docId: 'd-9', parseStatus: 'queued' } }),
    });
    const file = new File(['x'], 'a.md', { type: 'text/markdown' });
    const res = await ingestDocument(file, { source: 'wiki', chunkSize: 512 });
    expect(res.docId).toBe('d-9');
    const [url, init] = mockRawFetch.mock.calls[0];
    expect(String(url)).toContain('/v1/knowledge/docs/ingest');
    expect(init.method).toBe('POST');
  });
});
