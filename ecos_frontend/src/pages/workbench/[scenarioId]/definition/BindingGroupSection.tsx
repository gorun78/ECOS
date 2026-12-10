/**
 * BindingGroupSection — 场景定义页单个绑定分组（2026-12-07 B 批，自 DefinitionTab 抽取）。
 *
 * <p>交互：标题+当前数量+来源徽标+提示 → 选择器触发按钮（打开 AssetPickerDialog）
 * → 已绑定列表（可移除）。候选族加载状态/空因/错误由父级 options 透传，
 * 本组件只做呈现，不取数。</p>
 */
import React from 'react';
import { Plus, RefreshCw, X } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import {
  ASSET_SOURCE_META,
  type BindingGroupKey,
  type BindingOptionsState,
} from './bindingOptions';

interface Props {
  groupKey: BindingGroupKey;
  labelKey: string;
  hintKey: string;
  items: string[];
  options: BindingOptionsState | undefined;
  optionsLoading: boolean;
  onOpenPicker: () => void;
  onReload: () => void;
  onRemove: (id: string) => void;
  /** 2026-12-07 D 批：点击已绑定条目的只读预览 */
  onPreview?: (id: string) => void;
}

export default function BindingGroupSection({
  groupKey, labelKey, hintKey, items, options, optionsLoading, onOpenPicker, onReload, onRemove, onPreview,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const meta = ASSET_SOURCE_META[groupKey];

  const loading = optionsLoading || (options?.loading ?? false);
  const error = options?.error ?? null;
  const candidates = (options?.items ?? []).filter((o) => !items.includes(o.value));
  const selectable = candidates.length > 0;

  return (
    <div>
      {/* 标题行：组名 + 来源徽标 + 计数；说明文字改为 title 悬浮提示（2026-12-07 布局压缩：
          八组同屏时每条 hint 占一行纯属噪声，悬浮时按需可见） */}
      <div className="flex items-center justify-between mb-1 gap-2" title={t(hintKey)}>
        <div className="flex items-center gap-1.5 min-w-0">
          <span className={`text-xs font-semibold ${styles.cardText}`}>{t(labelKey)}</span>
          <span className={`text-[9px] px-1 py-0.5 rounded border font-mono shrink-0 ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}>
            {t(meta.badgeKey)}
          </span>
        </div>
        <span className={`text-[10px] shrink-0 ${styles.cardTextMuted}`}>{items.length}</span>
      </div>

      <div className="flex items-center gap-1.5 mb-1.5">
        {selectable ? (
          <button
            type="button"
            onClick={onOpenPicker}
            disabled={loading}
            aria-label={t(labelKey)}
            className={`flex-1 min-w-0 text-left text-xs rounded border px-2.5 py-1 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed ${styles.inputBg} ${styles.inputBorder} ${styles.cardTextMuted}`}
          >
            {t('workspace.def.binding_select_ph')} · {t('workspace.picker.open_hint')}
          </button>
        ) : (
          <div
            className={`flex-1 min-w-0 text-[11px] rounded border px-2.5 py-1 ${styles.inputBg} ${styles.inputBorder} ${styles.cardTextMuted}`}
            role="status"
          >
            {loading
              ? t('workspace.def.binding_loading')
              : error
                ? t('workspace.def.binding_load_failed', { msg: error })
                : (options?.emptyReason ?? t('workspace.def.binding_none'))}
          </div>
        )}
        {/* 候选为空/出错时给重试（不把失败伪装成「没有数据」） */}
        {!loading && !selectable && (
          <button
            type="button"
            onClick={onReload}
            aria-label={t('workspace.def.binding_reload')}
            className={`shrink-0 p-1.5 rounded border cursor-pointer ${styles.cardBg} ${styles.accentText} ${styles.accentBorder}`}
          >
            <RefreshCw size={11} />
          </button>
        )}
        {selectable && (
          <button
            type="button"
            onClick={onOpenPicker}
            disabled={loading}
            className={`shrink-0 inline-flex items-center gap-1 px-2 py-1.5 rounded border text-[11px] font-bold cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed ${styles.cardBg} ${styles.accentText} ${styles.accentBorder}`}
          >
            <Plus size={11} />
            {t('workspace.def.binding_add')}
          </button>
        )}
      </div>

      {items.length === 0 ? (
        <div className={`text-xs ${styles.cardTextMuted} border border-dashed ${styles.cardBorder} rounded p-3`}>
          {t('workspace.def.empty')}
        </div>
      ) : (
        <ul className="space-y-1">
          {items.map((id) => (
            <li key={id} className={`flex items-center justify-between gap-2 text-xs ${styles.cardText} font-mono border ${styles.cardBorder} rounded px-2 py-1`}>
              <button
                type="button"
                onClick={() => onPreview?.(id)}
                className="break-all text-left cursor-pointer hover:underline"
                title={id}
              >
                {id}
              </button>
              <button
                type="button"
                onClick={() => onRemove(id)}
                aria-label={t('workspace.def.binding_remove')}
                className={`shrink-0 p-0.5 rounded cursor-pointer ${styles.cardTextMuted} hover:opacity-70`}
              >
                <X size={12} />
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
