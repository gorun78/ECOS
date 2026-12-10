/**
 * OverviewTab — 场景工作区「概览」视图（2026-12-07 C 批，主方案 §5.2）。
 *
 * <p>组成：五视图导航条（概览/定义/运行/决策与行动/复盘）→ 业务目标与状态 →
 * D→I→K→W 链路卡（2026-12-07 样式统一：按工作台 tokens 自建，弃用 SMV 深色系组件）→
 * 定义完整度/上游缺口摘要（真实 `definition.upstream`）→ 最近运行（真实 question-runs）。</p>
 *
 * <p>禁假真理：覆盖率为空显示「未采集」；运行列表失败显示错误+重试；无运行显示空态。</p>
 */
import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Activity, AlertTriangle, ArrowRight, CheckCircle2, RefreshCw, Workflow } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';

import type { BusinessScenario } from '../../../project-workbench/types';
import {
  listQuestionRuns,
  type QuestionRunRecord,
} from '../../../../services/scenarioQuestionRunClient';
import logger from '../../../../services/logger';
import type { DefinitionVO } from '../../../../services/scenarioDefinitionClient';

/** D→I→K→W 主链四节点（土D/金I/水K/火W） */
const CHAIN: Array<{ key: 'datasets' | 'objectTypes' | 'knowledgeBases' | 'aiAgents'; titleKey: string; layerKey: string }> = [
  { key: 'datasets', titleKey: 'scenario.fusion.node.datasets.title', layerKey: 'scenario.fusion.node.datasets.layer' },
  { key: 'objectTypes', titleKey: 'scenario.fusion.node.objectTypes.title', layerKey: 'scenario.fusion.node.objectTypes.layer' },
  { key: 'knowledgeBases', titleKey: 'scenario.fusion.node.knowledgeBases.title', layerKey: 'scenario.fusion.node.knowledgeBases.layer' },
  { key: 'aiAgents', titleKey: 'scenario.fusion.node.aiAgents.title', layerKey: 'scenario.fusion.node.aiAgents.layer' },
];

interface Props {
  scenarioId: string;
  scenarioName: string;
  businessGoal?: string;
  status?: string;
  definition: DefinitionVO | null;
  /** 场景绑定的六类（用于链路图；与 SMV 同一展示模型） */
  bindings: BusinessScenario['bindings'];
  onGoDefinition: () => void;
  onGoRun: () => void;
}

export default function OverviewTab({
  scenarioId, scenarioName, businessGoal, status, definition, bindings, onGoDefinition, onGoRun,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const [runs, setRuns] = useState<QuestionRunRecord[]>([]);
  const [runsLoading, setRunsLoading] = useState(true);
  const [runsError, setRunsError] = useState<string | null>(null);

  const loadRuns = useCallback(async () => {
    setRunsLoading(true);
    setRunsError(null);
    try {
      setRuns(await listQuestionRuns(scenarioId, 5));
    } catch (e) {
      logger.error('overview-runs', e);
      setRunsError(e instanceof Error ? e.message : String(e));
    } finally {
      setRunsLoading(false);
    }
  }, [scenarioId]);

  useEffect(() => { void loadRuns(); }, [loadRuns]);

  const upstream = definition?.upstream;
  const missing = upstream?.missingEdges ?? [];
  const coverage = typeof upstream?.coverage === 'number' ? upstream.coverage : null;

  return (
    <div className="p-4 space-y-4">
      {/* 概览卡片：目标/状态/完整度/上游缺口 */}
      <section className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4 space-y-2`}>
        <div className="flex items-center gap-2 flex-wrap">
          <h2 className={`text-sm font-extrabold ${styles.cardText}`}>{t('workspace.ov.title')}</h2>
          {status ? (
            <span className={`text-[10px] border px-1.5 py-0.5 rounded font-mono ${styles.successBg} ${styles.successText} ${styles.successBorder}`}>
              {status}
            </span>
          ) : null}
          <span className={`text-[11px] ${styles.cardTextMuted}`}>
            {t('workspace.ov.completeness')}：
            {coverage === null ? t('workspace.ov.not_measured') : `${(coverage * 100).toFixed(1)}%`}
          </span>
          <div className="ml-auto flex items-center gap-1.5">
            <button
              type="button"
              onClick={onGoDefinition}
              className={`text-[11px] font-bold px-2 py-1 rounded border cursor-pointer ${styles.cardBg} ${styles.accentText} ${styles.accentBorder}`}
            >
              {t('workspace.ov.go_definition')}
            </button>
            <button
              type="button"
              onClick={onGoRun}
              className={`text-[11px] font-bold px-2 py-1 rounded border cursor-pointer ${styles.accentBg} ${styles.accentSolidText} ${styles.accentBorder}`}
            >
              {t('workspace.ov.go_run')}
            </button>
          </div>
        </div>
        <p className={`text-xs ${styles.cardTextMuted} max-w-3xl leading-relaxed`}>{businessGoal || '—'}</p>
        {missing.length > 0 ? (
          <div className={`px-2.5 py-2 rounded border text-[11px] ${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`}>
            <AlertTriangle size={11} className="inline mr-1" />
            {t('workspace.ov.upstream_missing', { n: missing.length })}
            <Link
              to={`/workbench/${scenarioId}?tab=definition`}
              className="ml-2 underline font-bold cursor-pointer"
            >
              {t('workspace.ov.go_fix')}
            </Link>
          </div>
        ) : (
          definition ? (
            <div className={`px-2.5 py-2 rounded border text-[11px] ${styles.successBg} ${styles.successText} ${styles.successBorder}`}>
              <CheckCircle2 size={11} className="inline mr-1" />
              {t('workspace.ov.upstream_ok')}
            </div>
          ) : null
        )}
      </section>

      {/* D→I→K→W 链路卡（2026-12-07 样式统一：不再嵌入 SMV fusion 的 --card 深色系，
          按工作台 tokens 重建同构四节点链路，视觉与其他区块一致） */}
      <section className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4`}>
        <h2 className={`text-xs font-bold uppercase ${styles.cardTextMuted} mb-3 flex items-center gap-1.5`}>
          <Workflow size={13} />
          {t('scenario.fusion.blockTitle')}
        </h2>
        <div className="grid grid-cols-1 md:grid-cols-4 gap-2">
          {CHAIN.map((node, idx) => {
            const items = bindings[node.key] ?? [];
            return (
              <React.Fragment key={node.key}>
                <div className={`rounded-lg border p-2.5 ${styles.cardBg} ${styles.cardBorder}`}>
                  <div className="flex items-center gap-1.5 mb-1.5">
                    <span className={`h-4 w-4 rounded-full flex items-center justify-center text-[9px] font-mono shrink-0 ${styles.accentBg} ${styles.accentSolidText}`}>
                      {idx + 1}
                    </span>
                    <span className={`text-[11px] font-bold ${styles.cardText}`}>{t(node.titleKey)}</span>
                  </div>
                  <div className={`text-[9px] font-mono mb-1.5 ${styles.cardTextMuted}`}>{t(node.layerKey)}</div>
                  {items.length === 0 ? (
                    <div className={`text-[10px] italic ${styles.cardTextMuted}`}>{t('scenario.fusion.unbound')}</div>
                  ) : (
                    <ul className="space-y-1">
                      {items.slice(0, 3).map((id) => (
                        <li key={id} className={`text-[10px] font-mono truncate border rounded px-1.5 py-0.5 ${styles.cardBorder} ${styles.cardText}`}>
                          {id}
                        </li>
                      ))}
                      {items.length > 3 && (
                        <li className={`text-[9px] ${styles.cardTextMuted}`}>+{items.length - 3}</li>
                      )}
                    </ul>
                  )}
                </div>
                {idx < CHAIN.length - 1 && (
                  <div className="hidden md:flex items-center justify-center -mx-1" aria-hidden>
                    <ArrowRight size={12} className={styles.cardTextMuted} />
                  </div>
                )}
              </React.Fragment>
            );
          })}
        </div>
      </section>

      {/* 最近运行（真实 question-runs，最多 5 条） */}
      <section className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4`}>
        <div className="flex items-center gap-2 mb-2">
          <h2 className={`text-xs font-bold uppercase ${styles.cardTextMuted} flex items-center gap-1.5`}>
            <Activity size={13} />
            {t('workspace.ov.recent_runs')}
          </h2>
          <button
            type="button"
            onClick={() => void loadRuns()}
            aria-label={t('workspace.l1.retry')}
            className={`ml-auto p-1 rounded border cursor-pointer ${styles.cardBg} ${styles.accentText} ${styles.accentBorder}`}
          >
            <RefreshCw size={10} />
          </button>
        </div>
        {runsLoading && <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.l1.loading')}</p>}
        {!runsLoading && runsError && (
          <p className={`text-xs ${styles.dangerText}`}>{t('workspace.l1.refresh_failed', { msg: runsError })}</p>
        )}
        {!runsLoading && !runsError && runs.length === 0 && (
          <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.ov.no_runs')}</p>
        )}
        {!runsLoading && !runsError && runs.length > 0 && (
          <ul className="space-y-1">
            {runs.map((r) => (
              <li key={r.id} className={`flex items-center gap-2 text-[11px] border ${styles.cardBorder} rounded px-2 py-1 ${styles.cardText}`}>
                <span className={`font-mono shrink-0 ${styles.cardTextMuted}`}>{r.intent || '—'}</span>
                <span className="truncate flex-1">{r.question || '—'}</span>
                <span className={`font-mono shrink-0 ${styles.cardTextMuted}`}>{r.id.slice(0, 12)}</span>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
