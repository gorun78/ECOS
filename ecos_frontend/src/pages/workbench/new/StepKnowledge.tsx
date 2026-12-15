/**
 * StepKnowledge — 向导第 2 步：四类知识来源（2026-12-11 批；2026-12-14 去向量库入口）。
 *
 * <p>数据现实（已核实，禁虚造）：知识库表无 VECTOR/GRAPH 类型字段——
 * 「通过本体获取的知识图谱」= 本体对象类型绑定（后端 Context Builder 还会派生
 * ONTOLOGY_DATA）；「基于文档生成的知识」用户可操作入口只有文档条目（向量库是其
 * 按文档域聚合的呈现形态，不单独可选）；规则库 / 认知资产各一组。四类均复用
 * {@code bindingOptions} 的候选加载单源，选择器复用 {@code AssetPickerDialog}
 * （含来源徽标/空态深链/搜索）。</p>
 *
 * <p>历史已绑定的知识库（KNOWLEDGE_BASE）不在本步显示，但仍在 {@code ALL_GROUP_KEYS}
 * 中随保存全量回传——「UI 无入口」不等于「清空旧数据」。</p>
 */
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { BookOpen, Brain, Link2, Plus, X } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { useMediaQuery } from '../../../hooks/useMediaQuery';
import {
  ASSET_SOURCE_META,
  loadBindingOptions,
  type BindingGroupKey,
  type BindingOptionsState,
} from '../[scenarioId]/definition/bindingOptions';
import AssetPickerDialog from '../[scenarioId]/definition/AssetPickerDialog';

/** 四类知识来源（顺序即展示顺序；来源徽标/深链取自 ASSET_SOURCE_META）。 */
export const KNOWLEDGE_CATEGORIES: ReadonlyArray<{
  key: BindingGroupKey;
  titleKey: string;
  hintKey: string;
  icon: typeof BookOpen;
}> = [
  { key: 'objectTypes', titleKey: 'workspace.new.kb.graph', hintKey: 'workspace.new.kb.graphHint', icon: Link2 },
  { key: 'knowledgeArticles', titleKey: 'workspace.new.kb.articles', hintKey: 'workspace.new.kb.articlesHint', icon: BookOpen },
  { key: 'ruleSets', titleKey: 'workspace.new.kb.rules', hintKey: 'workspace.new.kb.rulesHint', icon: BookOpen },
  { key: 'cognitiveAssets', titleKey: 'workspace.new.kb.cognitive', hintKey: 'workspace.new.kb.cognitiveHint', icon: Brain },
];

interface Props {
  scenarioId: string;
  bindings: Record<BindingGroupKey, string[]>;
  onChange: (key: BindingGroupKey, values: string[]) => void;
  disabled?: boolean;
}

export default function StepKnowledge({ scenarioId, bindings, onChange, disabled }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const isMobile = useMediaQuery('(max-width: 767px)');
  const [options, setOptions] = useState<Record<string, BindingOptionsState>>({});
  const [loading, setLoading] = useState(true);
  const [pickGroup, setPickGroup] = useState<BindingGroupKey | null>(null);

  const reload = useCallback(() => {
    setLoading(true);
    loadBindingOptions(true)
      .then((next) => setOptions(next as unknown as Record<string, BindingOptionsState>))
      .catch(() => setOptions({}))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { reload(); }, [reload]);

  const labelOf = useCallback((key: BindingGroupKey, value: string): string => {
    const item = options[key]?.items.find((o) => o.value === value);
    return item?.label ?? value;
  }, [options]);

  const totalBound = useMemo(
    () => KNOWLEDGE_CATEGORIES.reduce((n, c) => n + (bindings[c.key]?.length ?? 0), 0),
    [bindings],
  );

  return (
    <div className="space-y-3" data-testid="wizard-step-knowledge">
      <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.kb.hint')}</p>
      {KNOWLEDGE_CATEGORIES.map(({ key, titleKey, hintKey, icon: Icon }) => {
        const values = bindings[key] ?? [];
        const opt = options[key];
        const meta = ASSET_SOURCE_META[key];
        return (
          <div key={key} className={`rounded-lg border ${styles.cardBorder} p-3`} data-testid={`wizard-kb-${key}`}>
            <div className="flex items-start justify-between gap-2 flex-wrap">
              <div className="flex items-start gap-2">
                <Icon size={14} className={`mt-0.5 ${styles.accentText}`} />
                <div>
                  <p className={`text-xs font-bold ${styles.cardText}`}>{t(titleKey)}</p>
                  <p className={`text-[10px] ${styles.cardTextMuted}`}>{t(hintKey)}</p>
                </div>
              </div>
              <div className="flex items-center gap-2">
                <span className={`text-[10px] px-1.5 py-0.5 rounded border ${styles.cardBorder} ${styles.cardTextMuted}`}>
                  {t(meta.badgeKey)}
                </span>
                <button
                  type="button"
                  disabled={disabled || loading}
                  onClick={() => setPickGroup(key)}
                  className={`inline-flex items-center gap-1 text-[11px] px-2 py-1 rounded border ${styles.accentBorder} ${styles.accentText} cursor-pointer disabled:opacity-60`}
                >
                  <Plus size={11} />
                  {t('workspace.new.kb.add')}
                </button>
              </div>
            </div>
            {loading && <p className={`mt-2 text-[10px] ${styles.cardTextMuted}`}>{t('workspace.new.kb.loading')}</p>}
            {!loading && opt?.error && (
              <p className={`mt-2 text-[10px] ${styles.dangerText}`}>{t('workspace.new.kb.loadFailed', { msg: opt.error })}</p>
            )}
            {!loading && !opt?.error && opt && opt.items.length === 0 && (
              <p className={`mt-2 text-[10px] ${styles.cardTextMuted}`}>
                {opt.emptyReason ?? t('workspace.new.kb.empty')}
              </p>
            )}
            {values.length > 0 && (
              <div className="mt-2 flex flex-wrap gap-1.5">
                {values.map((v) => (
                  <span
                    key={v}
                    className={`inline-flex items-center gap-1 text-[11px] px-2 py-0.5 rounded-full border ${styles.cardBorder} ${styles.cardText}`}
                  >
                    {labelOf(key, v)}
                    {!disabled && (
                      <button
                        type="button"
                        aria-label={t('workspace.new.kb.remove')}
                        onClick={() => onChange(key, values.filter((x) => x !== v))}
                        className="cursor-pointer hover:opacity-70"
                      >
                        <X size={10} />
                      </button>
                    )}
                  </span>
                ))}
              </div>
            )}
          </div>
        );
      })}
      <p className={`text-[11px] font-semibold ${styles.cardText}`} data-testid="wizard-kb-total">
        {t('workspace.new.kb.total', { n: totalBound })}
      </p>

      <AssetPickerDialog
        open={pickGroup !== null}
        group={pickGroup ?? 'objectTypes'}
        title={t(pickGroup ? (KNOWLEDGE_CATEGORIES.find((c) => c.key === pickGroup)?.titleKey ?? 'workspace.new.kb.hint') : 'workspace.new.kb.hint')}
        scenarioId={scenarioId}
        options={pickGroup ? options[pickGroup] : undefined}
        excludeValues={pickGroup ? (bindings[pickGroup] ?? []) : []}
        fullScreen={isMobile}
        onClose={() => setPickGroup(null)}
        onPick={(value) => {
          if (!pickGroup) return;
          const cur = bindings[pickGroup] ?? [];
          if (!cur.includes(value)) onChange(pickGroup, [...cur, value]);
          setPickGroup(null);
        }}
        onReload={reload}
      />
    </div>
  );
}
