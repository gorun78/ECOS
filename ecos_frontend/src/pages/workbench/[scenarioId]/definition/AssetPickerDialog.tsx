/**
 * AssetPickerDialog — 场景绑定资产选择器（2026-12-07 B 批，ResourcePicker 化的场景内落地）。
 *
 * <p>替代裸 `<select>`：可搜索（label+hint 本地过滤）、来源工作台徽标、选中预览、
 * 空态如实原因、错态重试、候选为空时给「去来源工作台」拉式深链（ctx 上下文）。
 * 数据由父级以 `options` 传入（源自 loadBindingOptions 单源聚合，本组件零取数）。</p>
 *
 * <p>移动端策略：父级根据 `useMediaQuery` 传 `fullScreen`，弹层占满视口。
 * 六态：loading / error（原样 message）/ empty（emptyReason 或默认）/ boundary（无可选候选）。</p>
 */
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ExternalLink, RefreshCw, Search, X } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import { buildContextLink } from '../../../../navigation/contextParams';
import {
  ASSET_SOURCE_META,
  type BindingGroupKey,
  type BindingOption,
  type BindingOptionsState,
} from './bindingOptions';

interface Props {
  open: boolean;
  group: BindingGroupKey;
  /** 分组标题（已翻译） */
  title: string;
  scenarioId: string;
  options: BindingOptionsState | undefined;
  /** 已被选中的 value（禁重复选） */
  excludeValues: string[];
  fullScreen?: boolean;
  onClose: () => void;
  onPick: (value: string) => void;
  onReload: () => void;
}

export default function AssetPickerDialog({
  open, group, title, scenarioId, options, excludeValues, fullScreen, onClose, onPick, onReload,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [q, setQ] = useState('');
  const searchRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (open) {
      setQ('');
      // 打开后聚焦搜索框（键盘可直达）
      window.setTimeout(() => searchRef.current?.focus(), 30);
    }
  }, [open]);

  // Esc 关闭
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  const meta = ASSET_SOURCE_META[group];
  const loading = options?.loading ?? false;
  const error = options?.error ?? null;
  const all = useMemo(() => options?.items ?? [], [options]);

  const candidates = useMemo(() => {
    const kw = q.trim().toLowerCase();
    return all
      .filter((o) => !excludeValues.includes(o.value))
      .filter((o) => !kw || `${o.label} ${o.hint ?? ''} ${o.value}`.toLowerCase().includes(kw));
  }, [all, excludeValues, q]);

  if (!open) return null;

  const fixLink = meta.route
    ? buildContextLink(meta.route, { scenarioId, scenarioTab: 'definition', focus: group })
    : '';

  return (
    <div
      className={`fixed inset-0 z-50 flex items-center justify-center ${styles.overlayBg}`}
      onClick={onClose}
      role="presentation"
    >
      <div
        className={`${fullScreen ? 'w-full h-full rounded-none' : 'w-[560px] max-w-[92vw] max-h-[640px] rounded-xl'} border shadow-2xl flex flex-col ${styles.cardBg} ${styles.cardBorder}`}
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-label={`${t('workspace.picker.title')} - ${title}`}
      >
        {/* 头部：标题 + 来源徽标 + 关闭 */}
        <div className={`px-4 py-3 border-b ${styles.cardBorder} flex items-center gap-2 shrink-0`}>
          <h3 className={`text-sm font-bold ${styles.cardText}`}>{t('workspace.picker.title')} · {title}</h3>
          <span className={`text-[10px] px-1.5 py-0.5 rounded border font-mono shrink-0 ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}>
            {t(meta.badgeKey)}
          </span>
          <button
            type="button"
            onClick={onClose}
            aria-label={t('workspace.picker.close')}
            className={`ml-auto p-1 rounded cursor-pointer ${styles.cardTextMuted} hover:opacity-70`}
          >
            <X size={14} />
          </button>
        </div>

        {/* 搜索 */}
        <div className={`px-4 py-2 border-b ${styles.cardBorder} shrink-0`}>
          <div className={`flex items-center gap-2 rounded border px-2 py-1.5 ${styles.inputBg} ${styles.inputBorder}`}>
            <Search size={12} className={styles.cardTextMuted} />
            <input
              ref={searchRef}
              value={q}
              onChange={(e) => setQ(e.target.value)}
              placeholder={t('workspace.picker.search_ph')}
              aria-label={t('workspace.picker.search_ph')}
              className={`flex-1 min-w-0 text-xs bg-transparent outline-none ${styles.inputText}`}
            />
            <span className={`text-[10px] font-mono shrink-0 ${styles.cardTextMuted}`}>
              {t('workspace.picker.count', { n: candidates.length })}
            </span>
          </div>
        </div>

        {/* 候选列表 / 六态 */}
        <div className="flex-1 overflow-y-auto px-2 py-2 min-h-[120px]">
          {loading && (
            <div className={`flex items-center gap-2 text-xs py-6 justify-center ${styles.cardTextMuted}`}>
              <span className="h-3.5 w-3.5 animate-spin rounded-full border-2 border-current border-t-transparent opacity-60" />
              {t('workspace.picker.loading')}
            </div>
          )}
          {!loading && error && (
            <div className={`m-2 px-3 py-2 rounded border text-xs ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`} role="alert">
              {t('workspace.def.binding_load_failed', { msg: error })}
              <button
                type="button"
                onClick={onReload}
                className={`ml-2 inline-flex items-center gap-1 underline font-bold cursor-pointer`}
              >
                <RefreshCw size={10} />{t('workspace.def.binding_reload')}
              </button>
            </div>
          )}
          {!loading && !error && all.length === 0 && (
            <div className={`m-2 px-3 py-3 rounded border border-dashed text-xs text-center ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {options?.emptyReason ?? t('workspace.def.binding_none')}
            </div>
          )}
          {!loading && !error && all.length > 0 && candidates.length === 0 && (
            <div className={`m-2 px-3 py-3 rounded border border-dashed text-xs text-center ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {q.trim() ? t('workspace.picker.no_match') : t('workspace.picker.all_bound')}
            </div>
          )}
          {!loading && !error && candidates.map((o: BindingOption) => (
            <button
              key={o.value}
              type="button"
              onClick={() => { onPick(o.value); onClose(); }}
              className={`w-full text-left px-3 py-2 rounded flex items-start gap-2 cursor-pointer opacity-90 hover:opacity-100 ${styles.cardText} ${styles.sidebarHoverBg}`}
            >
              <div className="flex-1 min-w-0">
                <div className="text-xs font-semibold truncate">{o.label}</div>
                <div className={`text-[10px] font-mono truncate ${styles.cardTextMuted}`}>
                  {o.value}{o.hint ? ` · ${o.hint}` : ''}
                </div>
              </div>
            </button>
          ))}
        </div>

        {/* 底部：去来源工作台（仅当有来源页时渲染真实深链） */}
        <div className={`px-4 py-2.5 border-t ${styles.cardBorder} flex items-center justify-between gap-2 shrink-0`}>
          <span className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.picker.hint')}</span>
          {fixLink ? (
            <Link
              to={fixLink}
              className={`inline-flex items-center gap-1 text-[11px] font-bold px-2 py-1 rounded border cursor-pointer ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}
            >
              <ExternalLink size={11} />
              {t('workspace.picker.goto_source', { source: t(meta.badgeKey) })}
            </Link>
          ) : (
            <span className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.picker.no_source')}</span>
          )}
        </div>
      </div>
    </div>
  );
}
