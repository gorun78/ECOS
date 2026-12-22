/**
 * 文件夹数据源递归扫描 — 前端契约单测（node 环境，不依赖 DOM）。
 *
 * 守护点：
 *  1. listFolderFiles 映射保留后端返回的 path（递归下为相对路径），缺失时 undefined；
 *  2. 采集入参身份规则：`path ?? name`（递归下同名文件靠 path 区分，非递归两者相同）。
 */
import { describe, it, expect, vi, afterEach } from 'vitest';

vi.mock('../_base', () => ({
  get: vi.fn(),
  post: vi.fn(),
  del: vi.fn(),
  put: vi.fn(),
  postEmpty: vi.fn(),
  API_BASE: '/api',
  PIPELINE_DEFS: '',
  INTEGRATION: '',
}));

vi.mock('../../../../services/httpClient', () => ({
  API_BASE: '/api',
  rawAuthedUrlFetch: vi.fn(),
}));

import { get } from '../_base';
import { listFolderFiles, type FolderFileVo } from '../unstructured';

/** 与 FolderFilesPanel / 采集调用点一致的入参身份规则 */
const keyOf = (f: FolderFileVo) => f.path ?? f.name;

afterEach(() => vi.clearAllMocks());

describe('listFolderFiles 递归契约', () => {
  it('后端返回 path 时保留（递归扫描相对路径）', async () => {
    (get as ReturnType<typeof vi.fn>).mockResolvedValue([
      { name: 'report.pdf', path: 'a/report.pdf', size: 10, lastModified: '2026-12-15T00:00:00Z' },
      { name: 'report.pdf', path: 'b/report.pdf', size: 20 },
      { name: 'root.txt', path: 'root.txt', size: 5 },
    ]);

    const files = await listFolderFiles('fs-1');

    expect(files.map(keyOf)).toEqual(['a/report.pdf', 'b/report.pdf', 'root.txt']);
    expect(files[0].name).toBe('report.pdf');
  });

  it('后端未返回 path（旧口径）时回退 undefined，keyOf 退回 name', async () => {
    (get as ReturnType<typeof vi.fn>).mockResolvedValue([{ name: 'root.txt', size: 5 }]);

    const files = await listFolderFiles('fs-1');

    expect(files[0].path).toBeUndefined();
    expect(keyOf(files[0])).toBe('root.txt');
  });

  it('空名项被过滤（防脏数据进入选择集）', async () => {
    (get as ReturnType<typeof vi.fn>).mockResolvedValue([{ name: '' }, { name: 'ok.md' }]);

    const files = await listFolderFiles('fs-1');

    expect(files).toHaveLength(1);
    expect(files[0].name).toBe('ok.md');
  });
});
