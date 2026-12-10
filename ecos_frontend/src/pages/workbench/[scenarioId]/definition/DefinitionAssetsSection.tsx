/**
 * DefinitionAssetsSection — 定义页第二区「资源装配」（2026-12-07 重构批，自 DefinitionTab 抽取）。
 *
 * <p>交互改进：</p>
 * <ul>
 *   <li><b>层级聚类</b>：八个绑定组原为平铺长列，现按「数据(input)/知识(knowledge)/能力(capability)」
 *       三层分组，每层标已绑总数——用户按 D→I→K→W 链路心智定位；</li>
 *   <li><b>折叠记忆</b>：每层可折叠（默认全展开，保持 E2E 与「一眼看全」），折叠状态会话内保持；</li>
 *   <li><b>缺口优先级</b>：上游缺口清单从底部提到本区顶部，附「去修复」深链——先修因再装配。</li>
 * </ul>
 */
import React, { useState } from 'react';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import BindingGroupSection from './BindingGroupSection';
import type { BindingGroupKey, BindingOptionsState } from './bindingOptions';
import { buildContextLink } from '../../../../navigation/contextParams';

export interface GroupDef {
  key: BindingGroupKey;
  labelKey: string;
  hintKey: string;
}

interface UpstreamMissing {
  type?: string;
  reason?: string;
}

interface Props {
  scenarioId: string;
  groups: GroupDef[];
  bindingState: Record<BindingGroupKey, string[]>;
  options: Record<BindingGroupKey, BindingOptionsState> | null;
  optionsLoading: boolean;
  missing: UpstreamMissing[];
  fixRoutes: Record<string, { route: string; focus: BindingGroupKey }>;
  onOpenPicker: (key: BindingGroupKey) => void;
  onReload: () => void;
  onRemove: (key: BindingGroupKey, id: string) => void;
  onPreview: (key: BindingGroupKey, id: string) => void;
}

/** 三层聚类（与后端 D→I→K→W 链路同构） */
const LAYERS: Array<{ key: string; labelKey: string; groups: BindingGroupKey[] }> = [
  { key: 'input', labelKey: 'workspace.def.layer.input', groups: ['datasets', 'objectTypes'] },
  { key: 'knowledge', labelKey: 'workspace.def.layer.knowledge', groups: ['knowledgeBases', 'knowledgeArticles', 'cognitiveAssets', 'ruleSets'] },
  { key: 'capability', labelKey: 'workspace.def.layer.capability', groups: ['pipelines', 'aiAgents'] },
];

export default function DefinitionAssetsSection({
  scenarioId, groups, bindingState, options, optionsLoading, missing, fixRoutes,
  onOpenPicker, onReload, onRemove, onPreview,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({});

  const groupByKey = new Map(groups.map((g) => [g.key, g]));
  const totalBound = groups.reduce((n, g) => n + (bindingState[g.key]?.length ?? 0), 0);

  return (
    <section id="def-zone-assets" className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4 scroll-mt-24`}>
      <div className="flex items-center justify-between mb-3 gap-2 flex-wrap">
        <h3 className={`text-sm font-bold ${styles.cardText}`}>
          {t('workspace.def.data.title')}
          <span className={`ml-1.5 text-[10px] font-mono ${styles.cardTextMuted}`}>
            {t('workspace.def.assets.total', { n: totalBound })}
          </span>
        </h3>
        <span className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.def.zone.assets.desc')}</span>
      </div>

      {/* 上游缺口先行：知道差什么，装配动作才有方向 */}
      {missing.length > 0 && (
        <div className={`mb-3 text-xs ${styles.warningBg} ${styles.warningText} ${styles.warningBorder} rounded p-2`}>
          <div className="font-bold mb-1">{t('workspace.def.upstream.title')}</div>
          <ul className="space-y-1">
            {missing.map((m, i) => {
              const fix = fixRoutes[String(m.type ?? '').toUpperCase()];
              return (
                <li key={i}>
                  {t('workspace.def.upstream.item', { type: m.type, reason: m.reason ?? '' })}
                  {fix ? (
                    <Link
                      to={buildContextLink(fix.route, { scenarioId, scenarioTab: 'definition', focus: fix.focus })}
                      className={`ml-2 underline font-bold cursor-pointer ${styles.warningText}`}
                    >
                      {t('workspace.def.upstream.fix')}
                    </Link>
                  ) : null}
                </li>
              );
            })}
          </ul>
        </div>
      )}

      <div className="space-y-3">
        {LAYERS.map((layer) => {
          const layerGroups = layer.groups.map((k) => groupByKey.get(k)).filter(Boolean) as GroupDef[];
          const layerCount = layerGroups.reduce((n, g) => n + (bindingState[g.key]?.length ?? 0), 0);
          const isCollapsed = collapsed[layer.key] ?? false;
          return (
            <div key={layer.key} className={`rounded-lg border ${styles.cardBorder}`}>
              {/* 层级头：可折叠；层名 + 已绑计数 */}
              <button
                type="button"
                onClick={() => setCollapsed((prev) => ({ ...prev, [layer.key]: !isCollapsed }))}
                aria-expanded={!isCollapsed}
                className={`w-full flex items-center gap-1.5 px-3 py-2 cursor-pointer text-left ${styles.badgeBg} rounded-t-lg`}
              >
                {isCollapsed ? <ChevronRight size={12} className={styles.cardTextMuted} /> : <ChevronDown size={12} className={styles.cardTextMuted} />}
                <span className={`text-[11px] font-bold uppercase tracking-wide ${styles.cardText}`}>{t(layer.labelKey)}</span>
                <span className={`text-[10px] font-mono ${styles.cardTextMuted}`}>{t('workspace.def.layer.bound', { n: layerCount })}</span>
              </button>
              {!isCollapsed && (
                <div className="p-3 grid gap-3 grid-cols-1 lg:grid-cols-2">
                  {layerGroups.map((g) => (
                    <BindingGroupSection
                      key={g.key}
                      groupKey={g.key}
                      labelKey={g.labelKey}
                      hintKey={g.hintKey}
                      items={bindingState[g.key] ?? []}
                      options={options?.[g.key]}
                      optionsLoading={optionsLoading}
                      onOpenPicker={() => onOpenPicker(g.key)}
                      onReload={onReload}
                      onRemove={(id) => onRemove(g.key, id)}
                      onPreview={(id) => onPreview(g.key, id)}
                    />
                  ))}
                </div>
              )}
            </div>
          );
        })}
      </div>
    </section>
  );
}
