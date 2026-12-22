/**
 * PipelineListPanel — LogicView 左侧 Pipeline 列表（含新建入口）。
 * 由 LogicView.tsx 机械抽取（H6-T4），JSX 结构与样式与原文逐行一致。
 *
 * 2026-12-21 分组：按 `templateRef` 的 `builtin/` 前缀区分内置管线（来源真相由后端
 * `ecos_aip_pipeline.template_ref` 承载）。内置组**默认收起**且组头沉底对齐，
 * 与智能体侧同款交互（组头 = 带边框的显式按钮 + 计数 + 展开/收起文字）。
 * @license Apache-2.0
 */
import { useCallback, useMemo, useState } from 'react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import type { AIPLogicPipeline } from '../../../types/aiworkbench';
import { Icon } from './LogicIcon';

const GROUP_COLLAPSE_KEY = 'ecos.aiworkbench.pipelineList.collapsedGroups';

/** 内置判据：template_ref 以 builtin/ 开头（后端 AipPipelineTemplateService 口径）。 */
function isBuiltinPipeline(p: AIPLogicPipeline): boolean {
  return typeof p.templateRef === 'string' && p.templateRef.startsWith('builtin/');
}

export default function PipelineListPanel({
  pipelines,
  selectedPipelineId,
  onSelect,
  onCreate,
  onCreateFromTemplate,
}: {
  pipelines: AIPLogicPipeline[];
  selectedPipelineId: string;
  onSelect: (id: string) => void;
  onCreate: () => void;
  onCreateFromTemplate: () => void;
}) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  // 内置组默认收起（真值持久化在 localStorage；仅 UI 偏好，不含业务数据）
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>(() => {
    try {
      const raw = localStorage.getItem(GROUP_COLLAPSE_KEY);
      return raw ? JSON.parse(raw) : { builtin: true };
    } catch { return { builtin: true }; }
  });
  const toggleGroup = useCallback((key: string) => {
    setCollapsed(prev => {
      const next = { ...prev, [key]: !prev[key] };
      try { localStorage.setItem(GROUP_COLLAPSE_KEY, JSON.stringify(next)); } catch { /* 私隐模式忽略 */ }
      return next;
    });
  }, []);

  const builtinPipelines = useMemo(() => pipelines.filter(isBuiltinPipeline), [pipelines]);
  const customPipelines = useMemo(() => pipelines.filter(p => !isBuiltinPipeline(p)), [pipelines]);
  const grouped = builtinPipelines.length > 0;

  const renderGroupHeader = (key: string, label: string, count: number) => {
    const isCollapsed = collapsed[key];
    return (
      <button
        type="button"
        onClick={() => toggleGroup(key)}
        aria-expanded={!isCollapsed}
        title={isCollapsed ? t('aiworkbench.logic.list.groupExpand') : t('aiworkbench.logic.list.groupCollapse')}
        className={`w-full flex items-center gap-1.5 px-2 py-1.5 rounded-md border ${styles.cardBorder} ${styles.inputBg} text-[9px] font-extrabold uppercase tracking-wider ${styles.cardTextMuted} cursor-pointer hover:opacity-80`}
      >
        <Icon name={isCollapsed ? 'ChevronRight' : 'ChevronDown'} size={11} />
        <span>{label}</span>
        <span className={`px-1 rounded ${styles.badgeBg} ${styles.cardTextMuted} font-mono`}>{count}</span>
        <span className="ml-auto text-[8px] font-bold normal-case tracking-normal">
          {isCollapsed ? t('aiworkbench.logic.list.groupShow') : t('aiworkbench.logic.list.groupHide')}
        </span>
      </button>
    );
  };

  const renderPipelineCard = (p: AIPLogicPipeline, builtin: boolean) => {
    const isSelected = selectedPipelineId === p.id;
    return (
      <div
        key={p.id}
        onClick={() => onSelect(p.id)}
        className={`p-2.5 rounded-lg cursor-pointer transition-all flex flex-col gap-1.5 border ${
          isSelected
            ? `${styles.accentBg} ${styles.accentText} shadow-xs`
            : `${styles.cardBg} ${styles.cardBorder} ${styles.cardTextMuted} hover:opacity-80`
        }`}
      >
        <div className="flex items-center gap-1.5 font-bold">
          <Icon name="Cpu" size={12} className={isSelected ? `${styles.accentText} animate-pulse` : `${styles.cardTextMuted}`} />
          <span className="truncate">{p.name}</span>
          {builtin && (
            <span className={`ml-auto px-1 rounded-sm text-[8px] font-extrabold shrink-0 ${
              isSelected ? `${styles.cardBg} ${styles.accentText}` : `${styles.badgeBg} ${styles.accentText}`
            }`}>
              {t('aiworkbench.logic.list.builtinTag')}
            </span>
          )}
        </div>
        <p className={`text-[10px] line-clamp-2 leading-relaxed ${isSelected ? `${styles.cardTextMuted} opacity-70` : `${styles.cardTextMuted} opacity-80`}`}>
          {p.description}
        </p>
        <div className={`flex items-center justify-between text-[9px] border-t ${styles.inputBorder}/10 pt-1`}>
          <span className={`font-mono ${isSelected ? `${styles.cardTextMuted} opacity-70` : `${styles.cardTextMuted} opacity-80`}`}>{p.lastUpdated.split(' ')[0]}</span>
          <span className={`px-1 ${styles.successBg} ${styles.successText} rounded font-bold`}>{t('aiworkbench.logic.list.ready')}</span>
        </div>
      </div>
    );
  };

  return (
    <div className={`w-56 ${styles.cardBg} border-r ${styles.cardBorder} flex flex-col h-full shrink-0`}>
      <div className={`p-3 border-b ${styles.cardBorder} flex items-center justify-between ${styles.inputBg}`}>
        <span className={`font-bold ${styles.cardText}`}>{t('aiworkbench.logic.list.title', { count: pipelines.length })}</span>
        <div className="flex items-center gap-1">
          <button type="button"
            onClick={onCreateFromTemplate}
            className={`p-1 ${styles.cardBg} ${styles.cardBorder} border rounded-md transition-opacity hover:opacity-80 cursor-pointer`}
            title={t('aiworkbench.logic.template.entryTip')}
          >
            <Icon name="LayoutTemplate" size={12} className={styles.cardTextMuted} />
          </button>
          <button type="button"
            onClick={onCreate}
            className={`p-1 ${styles.accentBg} ${styles.accentHover} ${styles.accentText} border ${styles.accentBorder} rounded-md transition-colors cursor-pointer`}
            title={t('aiworkbench.logic.list.add')}
          >
            <Icon name="Plus" size={12} />
          </button>
        </div>
      </div>
      <div className="flex-1 overflow-y-auto p-1.5 flex flex-col gap-1">
        {grouped ? (
          <>
            <div className="space-y-1">
              {customPipelines.length > 0
                ? customPipelines.map(p => renderPipelineCard(p, false))
                : (
                  <p className={`px-2 py-1 text-[9px] ${styles.cardTextMuted} italic`}>
                    {t('aiworkbench.logic.list.customEmpty')}
                  </p>
                )}
            </div>
            <div className="space-y-1 mt-auto pt-1">
              {renderGroupHeader('builtin', t('aiworkbench.logic.list.groupBuiltin'), builtinPipelines.length)}
              {!collapsed.builtin && builtinPipelines.map(p => renderPipelineCard(p, true))}
            </div>
          </>
        ) : (
          pipelines.map(p => renderPipelineCard(p, false))
        )}
      </div>
    </div>
  );
}
