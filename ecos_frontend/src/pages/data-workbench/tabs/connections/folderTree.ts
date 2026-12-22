/* 文件夹数据源文件分组（按目录）纯逻辑 — 供 FolderFilesPanel「按文件夹」视图与单测复用。 */
import type { FolderFileVo } from '../../api';

/** 文件身份键：递归扫描下 path 为相对路径，非递归时与 name 相同。 */
export const folderKeyOf = (f: FolderFileVo) => f.path ?? f.name;

/** 单个文件夹分组（folder='' 表示根目录）。 */
export interface FolderGroup {
  folder: string;
  files: FolderFileVo[];
}

/**
 * 按目录分组：取 path 的末级 '/' 之前段为分组键；
 * 根目录排最前，其余分组与组内文件均按字典序。
 */
export function groupFilesByFolder(files: FolderFileVo[]): FolderGroup[] {
  const map = new Map<string, FolderFileVo[]>();
  for (const f of files) {
    const p = folderKeyOf(f);
    const i = p.lastIndexOf('/');
    const folder = i >= 0 ? p.slice(0, i) : '';
    const arr = map.get(folder);
    if (arr) arr.push(f); else map.set(folder, [f]);
  }
  return [...map.keys()]
    .sort((a, b) => a.localeCompare(b))
    .map(folder => ({
      folder,
      files: (map.get(folder) ?? []).slice().sort((a, b) => folderKeyOf(a).localeCompare(folderKeyOf(b))),
    }));
}
