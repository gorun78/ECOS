/**
 * NodeTraceList.tsx — 编排节点级轨迹列表（T-2.4，2026-12-01）。
 *
 * 消费 ai-engine 返回的 nodeTraces（原样透传），按时序展开每个节点：
 * 节点名 + 状态 + 耗时 + 输出摘要。失败节点高亮；无轨迹时显示「未返回轨迹」
 * 降级文案而非空白（不假绿）。
 *
 * @license Apache-2.0
 */
import React from 'react';
import { CheckCircle2, AlertTriangle, SkipForward, GitBranch } from 'lucide-react';
import { useLanguage } from '../../../../components/LanguageContext';
import { useTheme } from '../../../../components/ThemeContext';
import type { NodeTrace } from '../../../../services/scenarioQuestionRunClient';

interface Props {
  nodeTraces?: NodeTrace[] | null;
}

function statusIcon(status?: string) {
  const s = (status || '').toLowerCase();
  if (s === 'success' || s === 'completed' || s === 'ok') return <CheckCircle2 size={11} />;
  if (s === 'skipped') return <SkipForward size={11} />;
  return <AlertTriangle size={11} />;
}

export default function NodeTraceList({ nodeTraces }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const hasTraces = Array.isArray(nodeTraces) && nodeTraces.length > 0;

  return (
    <section className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-3`}>
      <div className="flex items-center justify-between mb-2">
        <h4 className={`text-xs font-bold ${styles.cardText} flex items-center gap-1.5`}>
          <GitBranch size={12} />
          {t('workspace.qrun.nodeTrace.title')}
        </h4>
        {hasTraces && (
          <span className={`text-[10px] font-mono ${styles.cardTextMuted}`}>
            {nodeTraces!.length} {t('workspace.qrun.nodeTrace.nodes')}
          </span>
        )}
      </div>
      {!hasTraces ? (
        <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.qrun.nodeTrace.empty')}</p>
      ) : (
        <ol className="space-y-1.5">
          {nodeTraces!.map((nt, i) => {
            const status = (nt.status || '').toLowerCase();
            const isFailed = status && status !== 'success' && status !== 'completed' && status !== 'ok' && status !== 'skipped';
            return (
              <li
                key={`${nt.nodeId ?? 'n'}-${i}`}
                className={`flex items-start gap-2 text-[11px] ${isFailed ? styles.dangerText : ''}`}
              >
                <span className={`shrink-0 mt-0.5 ${status === 'skipped' ? styles.cardTextMuted : isFailed ? styles.dangerText : styles.successText}`}>
                  {statusIcon(nt.status)}
                </span>
                <span className={`shrink-0 font-mono ${styles.cardTextMuted}`}>{nt.elapsedMs ?? 0}ms</span>
                <span className={`shrink-0 font-semibold ${styles.cardText}`}>{nt.label ?? nt.nodeId ?? '-'}</span>
                <span className={`${styles.cardTextMuted} break-all`}>{nt.outputSummary ?? nt.status ?? ''}</span>
              </li>
            );
          })}
        </ol>
      )}
    </section>
  );
}
