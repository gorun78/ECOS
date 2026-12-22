/**
 * 文件按文件夹分组纯逻辑单测（node 环境，不依赖 DOM）。
 * 守护点：根目录排最前、子目录按字典序、组内按路径排序、身份键 path ?? name。
 */
import { describe, it, expect } from 'vitest';
import { groupFilesByFolder, folderKeyOf } from '../folderTree';
import type { FolderFileVo } from '../../../api';

const f = (name: string, path?: string): FolderFileVo => ({ name, path });

describe('folderKeyOf', () => {
  it('有 path 用 path，无 path 回退 name', () => {
    expect(folderKeyOf(f('a.txt', 'sub/a.txt'))).toBe('sub/a.txt');
    expect(folderKeyOf(f('b.txt'))).toBe('b.txt');
  });
});

describe('groupFilesByFolder', () => {
  it('根目录文件独立成组且排最前', () => {
    const groups = groupFilesByFolder([
      f('nested.md', 'sub/nested.md'),
      f('root.txt', 'root.txt'),
      f('deep.pdf', 'sub/deeper/deep.pdf'),
    ]);
    expect(groups.map(g => g.folder)).toEqual(['', 'sub', 'sub/deeper']);
    expect(groups[0].files.map(folderKeyOf)).toEqual(['root.txt']);
  });

  it('组内与组间均按字典序', () => {
    const groups = groupFilesByFolder([
      f('z.md', 'b/z.md'),
      f('a.md', 'b/a.md'),
      f('x.md', 'a/x.md'),
    ]);
    expect(groups.map(g => g.folder)).toEqual(['a', 'b']);
    expect(groups[1].files.map(folderKeyOf)).toEqual(['b/a.md', 'b/z.md']);
  });

  it('无 path（非递归口径）全部归入根目录组', () => {
    const groups = groupFilesByFolder([f('a.txt'), f('b.txt')]);
    expect(groups).toHaveLength(1);
    expect(groups[0].folder).toBe('');
    expect(groups[0].files).toHaveLength(2);
  });

  it('空输入返回空分组', () => {
    expect(groupFilesByFolder([])).toEqual([]);
  });
});
