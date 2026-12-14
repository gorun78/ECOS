/**
 * StepOverview — 向导第 4 步：概览 + 上下文构建（2026-12-11 批）。
 *
 * <p>汇总三步输入（基本信息 / 四类绑定计数 / 心智模型与参数），并挂
 * {@code ContextLifecyclePanel}（非只读）做真实 prewarm / resolve——DRAFT 阶段
 * 就能看到上下文 digest 与来源。完成即跳场景运行页。</p>
 */
import React, { useMemo } from 'react';
import { ArrowRight, CheckCircle2 } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import ContextLifecyclePanel from '../[scenarioId]/definition/ContextLifecyclePanel';
import { KNOWLEDGE_CATEGORIES } from './StepKnowledge';
import type { ScenarioDraft } from './useScenarioDraft';

interface Props {
  draft: ScenarioDraft;
}

export default function StepOverview({ draft }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const navigate = useNavigate();

  const totals = useMemo(() => {
    const rows = KNOWLEDGE_CATEGORIES.map((c) => ({
      key: c.key,
      titleKey: c.titleKey,
      count: draft.bindings[c.key]?.length ?? 0,
    }));
    return { rows, sum: rows.reduce((n, r) => n + r.count, 0) };
  }, [draft.bindings]);

  const params = (draft.executor?.runParams ?? []).filter((r) => r.name.trim() && r.value.trim());

  return (
    <div className="space-y-4" data-testid="wizard-step-overview">
      <div className="grid gap-3 sm:grid-cols-2">
        <div className={`rounded-lg border ${styles.cardBorder} p-3`}>
          <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.new.review.basicTitle')}</p>
          <dl className={`mt-1.5 text-[11px] ${styles.cardTextMuted} space-y-0.5`}>
            <div className="flex justify-between gap-2"><dt>{t('workspace.new.basic.name')}</dt><dd className={styles.cardText}>{draft.basic.name || '—'}</dd></div>
            <div className="flex justify-between gap-2"><dt>{t('workspace.new.basic.department')}</dt><dd className={styles.cardText}>{draft.basic.department || '—'}</dd></div>
            <div className="flex justify-between gap-2"><dt>{t('workspace.new.basic.priority')}</dt><dd className={styles.cardText}>{draft.basic.priority}</dd></div>
          </dl>
        </div>
        <div className={`rounded-lg border ${styles.cardBorder} p-3`}>
          <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.new.review.modelTitle')}</p>
          <p className={`mt-1.5 text-[11px] ${styles.cardText}`}>
            {draft.executor?.name ?? t('workspace.new.review.modelNone')}
          </p>
          <p className={`text-[10px] ${styles.cardTextMuted}`}>
            {t('workspace.new.review.paramCount', { n: params.length })}
          </p>
        </div>
      </div>

      <div className={`rounded-lg border ${styles.cardBorder} p-3`}>
        <div className="flex items-center justify-between gap-2">
          <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.new.review.kbTitle')}</p>
          <span className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.kb.total', { n: totals.sum })}</span>
        </div>
        <ul className={`mt-1.5 grid gap-1 sm:grid-cols-2 text-[11px] ${styles.cardTextMuted}`}>
          {totals.rows.map((r) => (
            <li key={r.key} className="flex justify-between gap-2">
              <span>{t(r.titleKey)}</span>
              <span className={r.count > 0 ? styles.cardText : styles.cardTextMuted}>{r.count}</span>
            </li>
          ))}
        </ul>
      </div>

      {draft.scenarioId && (
        <div>
          <ContextLifecyclePanel scenarioId={draft.scenarioId} />
        </div>
      )}

      {draft.scenarioId && (
        <button
          type="button"
          onClick={() => navigate(`/workbench/${draft.scenarioId}?tab=run`)}
          className={`inline-flex items-center gap-1.5 text-xs font-bold px-3 py-1.5 rounded-lg ${styles.accentBg} ${styles.accentSolidText} cursor-pointer hover:opacity-90`}
        >
          <CheckCircle2 size={12} />
          {t('workspace.new.review.goRun')}
          <ArrowRight size={12} />
        </button>
      )}
    </div>
  );
}
