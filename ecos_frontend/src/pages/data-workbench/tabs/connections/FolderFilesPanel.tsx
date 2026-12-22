/* Extracted from ConnectionsTab.tsx */
import React from 'react';
import {
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  FolderOpen,
  RefreshCw
} from 'lucide-react';
import { useTheme } from "../../../../components/ThemeContext";
import type { FolderFileVo } from '../../api';
import { fmtBytes } from './constants';
import { folderKeyOf, groupFilesByFolder } from './folderTree';

/** 文件展示模式：平铺（分页）/ 按文件夹分组 */
export type FolderViewMode = 'flat' | 'tree';

interface FolderFilesPanelProps {
  folderFiles: FolderFileVo[];
  folderFilesLoading: boolean;
  selectedNames: Set<string>;
  setSelectedNames: (v: Set<string>) => void;
  viewMode: FolderViewMode;
  page: number;
  setPage: (v: number) => void;
  pageSize: number;
  t: (key: string) => string;
}

/** 文件夹数据源（fs）目录文件列表 — 以目录文件替代数据库表目录。
 *  递归扫描下 path 为相对根目录路径，选择身份与采集入参统一用 `path ?? name`（防同名文件互相覆盖）。
 *  flat=平铺分页；tree=按文件夹分组（组可折叠）。 */
export default function FolderFilesPanel({
  folderFiles, folderFilesLoading, selectedNames, setSelectedNames,
  viewMode, page, setPage, pageSize, t,
}: FolderFilesPanelProps) {
  const { styles } = useTheme();
  const [collapsed, setCollapsed] = React.useState<Set<string>>(new Set());

  if (folderFilesLoading) {
    return (
                <div className={`p-8 text-center ${styles.cardTextMuted} text-xs flex items-center justify-center gap-2`}>
                  <RefreshCw size={14} className="animate-spin" />
                  {t('dw.loading') || 'Loading...'}
                </div>
    );
  }

  if (folderFiles.length === 0) {
    return (
                <div className={`p-8 border border-dashed ${styles.cardBorder} rounded-xl text-center ${styles.cardTextMuted} text-xs flex flex-col items-center gap-2`}>
                  <FolderOpen size={24} className={`${styles.warningText}`} />
                  <span>{t('dw.folder.empty')}</span>
                  <span>{t('dw.folder.emptyHint')}</span>
                </div>
    );
  }

  const toggleOne = (key: string, checked: boolean) => {
    const next = new Set(selectedNames);
    if (checked) next.add(key); else next.delete(key);
    setSelectedNames(next);
  };

  /** 一组勾选框的共性：全选/半选/逐项 */
  const TriCheckbox = ({ keys }: { keys: string[] }) => {
    const all = keys.length > 0 && keys.every(k => selectedNames.has(k));
    const some = !all && keys.some(k => selectedNames.has(k));
    return (
      <input
        type="checkbox"
        className="accent-indigo-500"
        checked={all}
        ref={el => { if (el) el.indeterminate = some; }}
        onChange={e => {
          const next = new Set(selectedNames);
          if (e.target.checked) keys.forEach(k => next.add(k));
          else keys.forEach(k => next.delete(k));
          setSelectedNames(next);
        }}
        title={t('dw.ingest.selectAll') || '全选'}
      />
    );
  };

  const totalPages = Math.max(1, Math.ceil(folderFiles.length / pageSize));
  const curPage = Math.min(Math.max(1, page), totalPages);
  const pagedFiles = folderFiles.slice((curPage - 1) * pageSize, curPage * pageSize);

  const renderRows = (files: FolderFileVo[], displayPath: boolean) => files.map(f => {
    const key = folderKeyOf(f);
    const shown = displayPath ? key : f.name;
    return (
      <tr key={key} className={`border-t ${styles.cardBorder}`}>
        <td className={`px-2 py-1.5 ${styles.cardText}`}>
          <input
            type="checkbox"
            className="accent-indigo-500"
            checked={selectedNames.has(key)}
            onChange={e => toggleOne(key, e.target.checked)}
          />
        </td>
        <td className={`px-3 py-1.5 font-mono truncate max-w-0 ${styles.cardText}`} title={key}>{shown}</td>
        <td className={`px-3 py-1.5 font-mono ${styles.cardTextMuted}`}>{fmtBytes(f.size)}</td>
        <td className={`px-3 py-1.5 font-mono ${styles.cardTextMuted}`}>
          {f.lastModified ? new Date(f.lastModified).toLocaleString() : '-'}
        </td>
      </tr>
    );
  });

  const thead = (keys: string[]) => (
    <thead className={`${styles.sidebarBg} ${styles.cardTextMuted}`}>
      <tr>
        <th className="px-3 py-2 font-semibold w-8"><TriCheckbox keys={keys} /></th>
        <th className="px-3 py-2 font-semibold">{t('dw.folder.colName')}</th>
        <th className="px-3 py-2 font-semibold w-24">{t('dw.folder.colSize')}</th>
        <th className="px-3 py-2 font-semibold w-44">{t('dw.folder.colModified')}</th>
      </tr>
    </thead>
  );

  if (viewMode === 'tree') {
    const groups = groupFilesByFolder(folderFiles);
    const rootFiles = groups.find(g => g.folder === '')?.files ?? [];
    // 根目录文件先独立展示（如平铺表头所示），其余按文件夹分组
    const subtreeGroups = groups.filter(g => g.folder !== '');
    return (
      <div className={`border ${styles.cardBorder} rounded-xl overflow-hidden`}>
        {rootFiles.length > 0 && (
          <table className="w-full text-left text-[11px]">
            {thead(rootFiles.map(folderKeyOf))}
            <tbody>{renderRows(rootFiles, false)}</tbody>
          </table>
        )}
        {subtreeGroups.map(g => {
          const isCollapsed = collapsed.has(g.folder);
          const keys = g.files.map(folderKeyOf);
          return (
            <div key={g.folder} className={rootFiles.length > 0 ? `border-t ${styles.cardBorder}` : ''}>
              <button
                type="button"
                onClick={() => {
                  const next = new Set(collapsed);
                  if (next.has(g.folder)) next.delete(g.folder); else next.add(g.folder);
                  setCollapsed(next);
                }}
                className={`w-full flex items-center gap-1.5 px-3 py-1.5 text-[11px] font-semibold ${styles.sidebarBg} ${styles.cardText} hover:opacity-90 cursor-pointer`}
              >
                {isCollapsed ? <ChevronRight size={12} /> : <ChevronDown size={12} />}
                <FolderOpen size={12} className={styles.accentText} />
                <span className="truncate" title={g.folder}>{g.folder}</span>
                <span className={`ml-1 font-normal ${styles.cardTextMuted}`}>({g.files.length})</span>
                <span
                  className="ml-auto flex items-center px-1"
                  onClick={e => e.stopPropagation()}
                  role="presentation"
                >
                  <TriCheckbox keys={keys} />
                </span>
              </button>
              {!isCollapsed && (
                <table className="w-full text-left text-[11px]">
                  <tbody>{renderRows(g.files, false)}</tbody>
                </table>
              )}
            </div>
          );
        })}
      </div>
    );
  }

  // flat：全部文件平铺 + 分页
  return (
    <>
      <div className={`border ${styles.cardBorder} rounded-xl overflow-hidden`}>
        <table className="w-full text-left text-[11px]">
          {thead(pagedFiles.map(folderKeyOf))}
          <tbody>{renderRows(pagedFiles, true)}</tbody>
        </table>
      </div>
      {folderFiles.length > pageSize && (
        <div className={`flex items-center justify-between pt-2`}>
          <button type="button"
            onClick={() => setPage(Math.max(1, curPage - 1))}
            disabled={curPage <= 1}
            className={`px-3 py-1 text-[10px] rounded border ${styles.cardBorder} ${styles.cardTextMuted} hover:${styles.accentText} cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed flex items-center gap-1`}
          >
            <ChevronLeft size={11} />
            {t("dw.conn.pagePrev")}
          </button>
          <span className={`text-[10px] ${styles.cardTextMuted} font-mono`}>
            {t("dw.conn.pageInfo").replace('{page}', String(curPage)).replace('{total}', String(totalPages))}
          </span>
          <button type="button"
            onClick={() => setPage(Math.min(totalPages, curPage + 1))}
            disabled={curPage >= totalPages}
            className={`px-3 py-1 text-[10px] rounded border ${styles.cardBorder} ${styles.cardTextMuted} hover:${styles.accentText} cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed flex items-center gap-1`}
          >
            {t("dw.conn.pageNext")}
            <ChevronRight size={11} />
          </button>
        </div>
      )}
    </>
  );
}
