/**
 * StepPublish — 定义页向导第 4 步：概览 + 上下文构建 + 就绪清单 + 版本（2026-12-12 批）。
 *
 * <p>概览与上下文面板复用新建向导 {@link StepOverview}（含 ContextLifecyclePanel 真实
 * prewarm/resolve 与「去运行」）；构建上下文保留旧定义页的 ScenarioContextBuilder
 * （来源版本解析能力不丢）。就绪清单口径与旧页逐字一致：仅「名称」阻断，
 * 成功标准/绑定/上游完整度为建议项——后端发布并不硬拦这些，前端硬拦会破坏正式演练
 * E2E 的 200 断言。</p>
 */
import React, { useMemo } from 'react';
import { Check, Circle, GitBranch } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import type { DefinitionVO } from '../../../../services/scenarioDefinitionClient';
import type { ReadinessItemLike } from './useDefinitionWizard';
import StepOverview from '../../new/StepOverview';
import ScenarioContextBuilder from './ScenarioContextBuilder';
import type { ScenarioDraft } from '../../new/useScenarioDraft';

interface Props {
  scenarioId: string;
  definition: DefinitionVO | null;
  draft: ScenarioDraft;
  readiness: ReadinessItemLike[];
}

export default function StepPublish({ scenarioId, definition, draft, readiness }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const versions = useMemo(() => definition?.versions ?? [], [definition]);
  const blockers = readiness.filter((r) => r.blocking && !r.done);

  return (
    <div className="space-y-4" data-testid="wizard-step-publish">
      <StepOverview draft={draft} />

      <div className="flex items-center justify-between gap-2 flex-wrap">
        <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.def.zone.publish')}</p>
        <ScenarioContextBuilder scenarioId={scenarioId} definition={definition} />
      </div>

      {/* 就绪清单（testid 与旧页一致） */}
      <div className={`rounded-lg border ${styles.cardBorder} p-3 space-y-1.5`}>
        <p className={`text-[11px] font-semibold ${styles.cardText}`} data-testid="def-readiness-summary">
          {blockers.length === 0
            ? t('workspace.def.readiness.ready')
            : t('workspace.def.readiness.blocked_hint', { n: blockers.length })}
        </p>
        <ul className={`text-[11px] space-y-1 ${styles.cardTextMuted}`} data-testid="def-readiness-list">
          {readiness.map((r) => (
            <li key={r.key} className="flex items-center gap-1.5">
              {r.done
                ? <Check size={11} className={styles.successText} />
                : <Circle size={11} className={r.blocking ? styles.dangerText : styles.cardTextMuted} />}
              <span className={r.done ? styles.cardText : undefined}>{t(r.labelKey)}</span>
              {!r.done && (
                <span className={`text-[10px] ${r.blocking ? styles.dangerText : styles.cardTextMuted}`}>
                  {r.blocking ? t('workspace.def.readiness.blocking') : t('workspace.def.readiness.suggest')}
                </span>
              )}
            </li>
          ))}
        </ul>
      </div>

      {/* 版本列表 */}
      <div className={`rounded-lg border ${styles.cardBorder} p-3 space-y-1.5`} data-testid="def-versions">
        <p className={`text-[11px] font-semibold ${styles.cardText} inline-flex items-center gap-1`}>
          <GitBranch size={11} />
          {t('workspace.defwiz.versions')}
        </p>
        {versions.length === 0 && (
          <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.defwiz.noVersions')}</p>
        )}
        <ul className={`text-[11px] space-y-1 ${styles.cardTextMuted}`}>
          {[...versions]
            .sort((a, b) => Number(b.version) - Number(a.version))
            .slice(0, 8)
            .map((v) => (
              <li key={v.id ?? `${v.version}`} className="flex items-center gap-2 flex-wrap">
                <span className={`font-mono ${styles.cardText}`}>v{v.version}</span>
                <span className={`px-1.5 py-0.5 rounded border text-[10px] ${
                  String(v.status).toUpperCase() === 'RELEASED'
                    ? `${styles.successBg} ${styles.successText} ${styles.successBorder}`
                    : `${styles.cardBorder} ${styles.cardTextMuted}`
                }`}>
                  {v.status}
                </span>
                {v.releasedTime && <span className="text-[10px]">{String(v.releasedTime).slice(0, 19)}</span>}
                {v.artifactDigest && (
                  <span className="font-mono text-[10px]">{String(v.artifactDigest).slice(0, 16)}…</span>
                )}
              </li>
            ))}
        </ul>
      </div>
    </div>
  );
}
