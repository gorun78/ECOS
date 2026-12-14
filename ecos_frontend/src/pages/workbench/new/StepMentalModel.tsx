/**
 * StepMentalModel — 向导第 3 步：心智模型选择 + 处理流程预览 + 输入参数（2026-12-11 批）。
 *
 * <p>模型清单来自新只读端点 {@code GET /available/mental-models}（不含流程图）；
 * 流程图按选中模型的 pipelineId 走既有 {@code fetchPipelineDefinition} 取
 * （失败如实空图 + 重试，不伪造节点）。pipelineId 为空的模型置灰标注「未接线」
 * （运行链路会 409，向导如实前置提示）。</p>
 *
 * <p>输入参数：场景级键值（name/value/description），保存时落
 * {@code contextConfig.runParams}，运行链路真实消费（显式入参 &gt; 场景参数 &gt; 默认）。</p>
 */
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Plus, RefreshCw, Trash2 } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { apiFetchData } from '../../../api';
import { WORKSPACE_SCENARIOS_BASE } from '../../../services/scenarioActionClient';
import { fetchPipelineDefinition } from '../../aiworkbench/api';
import type { AIPLogicPipeline } from '../../../types/aiworkbench';
import FlowPreview from './FlowPreview';
import type { ExecutorConfig, RunParamRow } from './useScenarioDraft';

interface MentalModelOption {
  id: string;
  code: string;
  name: string;
  description?: string | null;
  pipelineId?: string | null;
}

// 族基址单源（#145/B6-2）：不在此自建 `${API_BASE}/v1/workspace/scenarios`
const MENTAL_MODELS_URL = `${WORKSPACE_SCENARIOS_BASE}/available/mental-models`;

interface Props {
  value: ExecutorConfig | null;
  onChange: (next: ExecutorConfig | null) => void;
  disabled?: boolean;
  isMobile?: boolean;
}

export default function StepMentalModel({ value, onChange, disabled, isMobile }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [models, setModels] = useState<MentalModelOption[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [pipeline, setPipeline] = useState<AIPLogicPipeline | null>(null);
  const [pipelineLoading, setPipelineLoading] = useState(false);
  const [pipelineError, setPipelineError] = useState<string | null>(null);

  const loadModels = useCallback(() => {
    setLoading(true);
    setError(null);
    apiFetchData<MentalModelOption[]>(MENTAL_MODELS_URL)
      .then((rows) => setModels(Array.isArray(rows) ? rows : []))
      .catch((e: unknown) => setError(e instanceof Error ? e.message : String(e)))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { loadModels(); }, [loadModels]);

  const selected = useMemo(
    () => models.find((m) => m.code === value?.code) ?? null,
    [models, value?.code],
  );

  // 选中模型即取流程（失败空图 + 可选重试；不伪造）
  const loadFlow = useCallback((pipelineId: string) => {
    setPipelineLoading(true);
    setPipelineError(null);
    fetchPipelineDefinition(pipelineId)
      .then((p) => setPipeline(p))
      .catch((e: unknown) => {
        setPipeline(null);
        setPipelineError(e instanceof Error ? e.message : String(e));
      })
      .finally(() => setPipelineLoading(false));
  }, []);

  useEffect(() => {
    if (selected?.pipelineId) {
      loadFlow(selected.pipelineId);
    } else {
      setPipeline(null);
      setPipelineError(null);
    }
  }, [selected?.pipelineId, loadFlow]);

  const pick = (m: MentalModelOption) => {
    if (disabled || !m.pipelineId) return;
    if (value?.code === m.code) return;
    onChange({
      type: 'MENTAL_MODEL',
      code: m.code,
      name: m.name,
      pipelineId: m.pipelineId,
      runParams: value?.runParams ?? [],
    });
  };

  const patchParams = (rows: RunParamRow[]) => {
    if (!value) return;
    onChange({ ...value, runParams: rows });
  };

  const inputCls = `text-xs rounded border px-2 py-1 ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}`;

  return (
    <div className="space-y-3" data-testid="wizard-step-model">
      {loading && <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.model.loading')}</p>}
      {!loading && error && (
        <div className="flex items-center gap-2 flex-wrap">
          <p className={`text-[11px] ${styles.dangerText}`}>{t('workspace.new.model.loadFailed', { msg: error })}</p>
          <button type="button" onClick={loadModels} className={`inline-flex items-center gap-1 text-[11px] px-2 py-0.5 rounded border ${styles.cardBorder} ${styles.cardText} cursor-pointer`}>
            <RefreshCw size={10} />
            {t('common.retry')}
          </button>
        </div>
      )}
      {!loading && !error && models.length === 0 && (
        <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.model.empty')}</p>
      )}

      <div className="grid gap-2 sm:grid-cols-2" role="radiogroup" aria-label={t('workspace.new.model.aria')}>
        {models.map((m) => {
          const active = value?.code === m.code;
          const wired = Boolean(m.pipelineId);
          return (
            <button
              key={m.code}
              type="button"
              role="radio"
              aria-checked={active}
              disabled={disabled || !wired}
              onClick={() => pick(m)}
              title={m.description ?? ''}
              className={`text-left rounded-lg border p-2.5 transition ${
                active ? `${styles.accentBorder} ${styles.accentBg}` : `${styles.cardBorder} ${styles.cardBg}`
              } ${wired ? 'cursor-pointer hover:opacity-90' : 'opacity-60 cursor-not-allowed'}`}
            >
              <p className={`text-xs font-bold ${active ? styles.accentSolidText : styles.cardText}`}>{m.name}</p>
              <p className={`text-[10px] ${active ? styles.accentSolidText : styles.cardTextMuted} line-clamp-2`}>
                {m.description || '—'}
              </p>
              {!wired && (
                <p className={`mt-1 text-[10px] font-semibold ${styles.warningText}`}>{t('workspace.new.model.notWired')}</p>
              )}
            </button>
          );
        })}
      </div>

      {selected && (
        <div className="space-y-2">
          <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.new.model.flowTitle')}</p>
          {pipelineError && selected.pipelineId && (
            <button
              type="button"
              onClick={() => loadFlow(selected.pipelineId!)}
              className={`inline-flex items-center gap-1 text-[11px] px-2 py-0.5 rounded border ${styles.cardBorder} ${styles.cardText} cursor-pointer`}
            >
              <RefreshCw size={10} />
              {t('common.retry')}
            </button>
          )}
          <FlowPreview pipeline={pipeline} loading={pipelineLoading} error={pipelineError} isMobile={isMobile} />
        </div>
      )}

      {selected && (
        <div className="space-y-2" data-testid="wizard-run-params">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <p className={`text-xs font-bold ${styles.cardText}`}>{t('workspace.new.model.paramsTitle')}</p>
            <button
              type="button"
              disabled={disabled}
              onClick={() => patchParams([...(value?.runParams ?? []), { name: '', value: '', description: '' }])}
              className={`inline-flex items-center gap-1 text-[11px] px-2 py-1 rounded border ${styles.accentBorder} ${styles.accentText} cursor-pointer disabled:opacity-60`}
            >
              <Plus size={11} />
              {t('workspace.new.model.paramAdd')}
            </button>
          </div>
          <p className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.new.model.paramsHint')}</p>
          {(value?.runParams ?? []).length === 0 && (
            <p className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.new.model.paramsEmpty')}</p>
          )}
          {(value?.runParams ?? []).map((row, idx) => (
            <div key={idx} className="grid grid-cols-1 sm:grid-cols-[1fr_1fr_1.4fr_auto] gap-1.5 items-center">
              <input
                className={inputCls}
                disabled={disabled}
                value={row.name}
                placeholder={t('workspace.new.model.paramName')}
                onChange={(e) => patchParams((value?.runParams ?? []).map((r, i) => i === idx ? { ...r, name: e.target.value } : r))}
              />
              <input
                className={inputCls}
                disabled={disabled}
                value={row.value}
                placeholder={t('workspace.new.model.paramValue')}
                onChange={(e) => patchParams((value?.runParams ?? []).map((r, i) => i === idx ? { ...r, value: e.target.value } : r))}
              />
              <input
                className={inputCls}
                disabled={disabled}
                value={row.description}
                placeholder={t('workspace.new.model.paramDesc')}
                onChange={(e) => patchParams((value?.runParams ?? []).map((r, i) => i === idx ? { ...r, description: e.target.value } : r))}
              />
              <button
                type="button"
                disabled={disabled}
                aria-label={t('workspace.new.model.paramRemove')}
                onClick={() => patchParams((value?.runParams ?? []).filter((_, i) => i !== idx))}
                className={`p-1.5 rounded border ${styles.cardBorder} ${styles.dangerText} cursor-pointer disabled:opacity-60`}
              >
                <Trash2 size={12} />
              </button>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
