/**
 * ReviewTab — 场景工作区「复盘」视图（2026-12-07 C 批，主方案 §5.2）。
 *
 * <p>列出该场景最近运行（真实 question-runs），每行提供「复盘」入口打开既有
 * `RetrospectiveDrawer`（运行段 + 认知段独立降级，服务端原值，不合成结论）。</p>
 */
import React, { useCallback, useEffect, useState } from 'react';
import { BookOpen, RefreshCw } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import {
  listQuestionRuns,
  type QuestionRunRecord,
} from '../../../../services/scenarioQuestionRunClient';
import logger from '../../../../services/logger';
import RetrospectiveDrawer from '../run/RetrospectiveDrawer';
import ContextLifecyclePanel from "../definition/ContextLifecyclePanel";

interface Props {
  scenarioId: string;
}

export default function ReviewTab({ scenarioId }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [runs, setRuns] = useState<QuestionRunRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [retroRunId, setRetroRunId] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setRuns(await listQuestionRuns(scenarioId, 20));
    } catch (e) {
      logger.error('review-runs', e);
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, [scenarioId]);

  useEffect(() => { void load(); }, [load]);

  return (
    <div className="p-4 space-y-3">
      {/* 复盘：展示本次/当前上下文摘要与来源（运行依托上下文，复盘可还原） */}
      <ContextLifecyclePanel scenarioId={scenarioId} readOnly />
      <div className="flex items-center gap-2">
        <h2 className={`text-sm font-extrabold ${styles.cardText} flex items-center gap-1.5`}>
          <BookOpen size={14} />
          {t('workspace.review.title')}
        </h2>
        <button
          type="button"
          onClick={() => void load()}
          aria-label={t('workspace.l1.retry')}
          className={`ml-auto p-1 rounded border cursor-pointer ${styles.cardBg} ${styles.accentText} ${styles.accentBorder}`}
        >
          <RefreshCw size={10} />
        </button>
      </div>
      <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.review.subtitle')}</p>

      {loading && <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.l1.loading')}</p>}
      {!loading && error && (
        <p className={`text-xs ${styles.dangerText}`}>{t('workspace.l1.refresh_failed', { msg: error })}</p>
      )}
      {!loading && !error && runs.length === 0 && (
        <div className={`px-4 py-8 rounded border text-center text-xs ${styles.cardBorder} ${styles.cardBg} ${styles.cardTextMuted}`}>
          {t('workspace.review.no_runs')}
        </div>
      )}
      {!loading && !error && runs.length > 0 && (
        <ul className="space-y-1.5">
          {runs.map((r) => (
            <li key={r.id} className={`flex items-center gap-2 text-xs border ${styles.cardBorder} rounded px-2.5 py-1.5 ${styles.cardText}`}>
              <span className={`font-mono text-[10px] shrink-0 ${styles.cardTextMuted}`}>{r.intent || '—'}</span>
              <span className="truncate flex-1">{r.question || '—'}</span>
              <span className={`font-mono text-[10px] shrink-0 ${styles.cardTextMuted}`}>{r.id.slice(0, 12)}</span>
              <button
                type="button"
                onClick={() => setRetroRunId(r.id)}
                className={`shrink-0 text-[10px] font-bold px-2 py-0.5 rounded border cursor-pointer ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}
              >
                {t('workspace.review.open')}
              </button>
            </li>
          ))}
        </ul>
      )}

      {retroRunId && (
        <RetrospectiveDrawer
          scenarioId={scenarioId}
          runId={retroRunId}
          onClose={() => setRetroRunId(null)}
        />
      )}
    </div>
  );
}
