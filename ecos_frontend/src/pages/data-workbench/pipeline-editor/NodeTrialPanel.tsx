/**
 * NodeTrialPanel — 单节点试跑（属性面板内嵌）。
 *
 * Phase 3 (单节点试跑): lets the user paste sample input rows for the
 * selected 纯内存算子 and run POST /api/v1/pipeline/trial. Output rows are
 * shown inline. Write nodes / source nodes are rejected by the backend; the
 * panel shows the backend error text verbatim (no fake success).
 *
 * @license Apache-2.0
 */

import React, { useCallback, useState } from 'react';
import { FlaskConical, Play } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { trialPipelineNode } from '../api/pipeline';
import type { PipelineTrialResult } from '../api/pipeline';

/** 可试跑的纯内存算子（与后端 PipelineTrialService.TRIALABLE_TYPES 同源）。 */
export const TRIALABLE_NODE_TYPES = new Set([
  'TRANSFORM_FILTER', 'TRANSFORM_SELECT', 'TRANSFORM_AGGREGATE',
  'TRANSFORM_DISTINCT', 'TRANSFORM_SORT',
]);

const DEFAULT_SAMPLE = '[{"id":1,"amount":50,"status":"PAID"},{"id":2,"amount":150,"status":"PAID"}]';

interface NodeTrialPanelProps {
  nodeType: string;
  config: Record<string, unknown>;
}

const NodeTrialPanel: React.FC<NodeTrialPanelProps> = ({ nodeType, config }) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [sampleText, setSampleText] = useState(DEFAULT_SAMPLE);
  const [running, setRunning] = useState(false);
  const [result, setResult] = useState<PipelineTrialResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const runTrial = useCallback(async () => {
    setError(null);
    setResult(null);
    let rows: Record<string, unknown>[];
    try {
      const parsed = JSON.parse(sampleText);
      if (!Array.isArray(parsed)) throw new Error('not an array');
      rows = parsed as Record<string, unknown>[];
    } catch {
      setError(t('dw.pipeline.trial.invalidJson'));
      return;
    }
    setRunning(true);
    try {
      const r = await trialPipelineNode({ type: nodeType, config, inputRows: rows });
      setResult(r);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setRunning(false);
    }
  }, [nodeType, config, sampleText, t]);

  if (!TRIALABLE_NODE_TYPES.has(nodeType)) return null;

  return (
    <div className={`border-b ${styles.cardBorder}`}>
      <div className={`flex items-center justify-between px-3 py-2 ${styles.cardBorder} border-b`}>
        <span className={`flex items-center gap-1.5 text-xs font-bold ${styles.cardText}`}>
          <FlaskConical size={13} /> {t('dw.pipeline.trial.title')}
        </span>
        <button
          type="button"
          onClick={runTrial}
          disabled={running}
          className={`flex items-center gap-1 px-2 py-0.5 text-[11px] rounded ${styles.accentBg} ${styles.cardText} hover:opacity-90 disabled:opacity-50`}
        >
          <Play size={11} /> {running ? t('dw.pipeline.trial.running') : t('dw.pipeline.trial.run')}
        </button>
      </div>
      <div className="px-3 pb-3 space-y-2">
        <div>
          <div className={`text-[10px] uppercase tracking-wider mb-1 ${styles.cardTextMuted}`}>
            {t('dw.pipeline.trial.sampleInput')}
          </div>
          <textarea
            value={sampleText}
            onChange={(e) => setSampleText(e.target.value)}
            rows={3}
            spellCheck={false}
            className={`w-full px-2 py-1.5 text-[11px] font-mono rounded border ${styles.cardBorder} ${styles.sidebarBg} ${styles.cardText} outline-none resize-y`}
          />
        </div>
        {error && (
          <div className={`text-[11px] p-2 rounded border ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`}>
            {error}
          </div>
        )}
        {result && (
          <div className={`text-[11px] p-2 rounded border ${styles.successBg} ${styles.successText} ${styles.successBorder}`}>
            <div>
              {t('dw.pipeline.trial.resultSummary', {
                rows: result.outputRows, cols: result.columnsOut.join(', ') || '-', ms: result.elapsedMs,
              })}
            </div>
            {result.sampleRows.length > 0 && (
              <pre className={`mt-1 max-h-40 overflow-auto whitespace-pre-wrap font-mono text-[10px] ${styles.cardText}`}>
                {JSON.stringify(result.sampleRows, null, 2)}
              </pre>
            )}
          </div>
        )}
      </div>
    </div>
  );
};

export default NodeTrialPanel;
