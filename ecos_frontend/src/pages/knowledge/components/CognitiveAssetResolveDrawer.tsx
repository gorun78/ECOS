/**
 * CognitiveAssetResolveDrawer — 认知资产只读解析抽屉（议题1 / 补充设计 §13 SUP-COG-02）。
 *
 * 打开即调 resolveCognitiveAsset 真实解析（服务端按 bel/hyp/mod 前缀路由）。
 * 六态矩阵（前端铁律 §8）：加载 / 空(lifecycle null→legacy 展示) / 错误(503 横幅+traceId+重试) / 边界 / 权限 / 离线。
 * 无假真理：解析失败一律如实呈现错误态，绝不用列表行兜底冒充解析结果。
 * 只读：无编辑/导入按钮（§8.4 C/K 互斥守护）。
 */
import React, { useCallback, useEffect, useState } from 'react';
import { X, AlertTriangle, RefreshCw, Loader2 } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import {
  resolveCognitiveAsset,
  fetchDecisionBasisDetail,
  isCognitiveApiError,
  type CognitiveAssetResolution,
} from '../../../services/cognitiveClient';
import {
  assetStatusLabelKey,
  probKindLabelKey,
  isUncalibratedKind,
  isLegacyKind,
  resolveRouteFor,
  projectDecisionBasisDetail,
} from '../services/cognitiveAsset';

interface Props {
  assetId: string | null;
  /** 选中行资产类（BELIEF/HYPOTHESIS/MODEL/DECISION_BASIS）；null → 按前缀推断（bel/hyp/mod） */
  assetClass?: string | null;
  onClose: () => void;
}

type State =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'ok'; data: CognitiveAssetResolution; decision?: Record<string, unknown> }
  | { kind: 'error'; code: string; status: number; message: string; traceId?: string };

function Field({ label, value }: { label: string; value: React.ReactNode }) {
  const { styles } = useTheme();
  return (
    <div className="flex flex-col gap-0.5">
      <span className="text-[10px] uppercase tracking-wider opacity-50">{label}</span>
      <span className={`text-xs ${styles.cardText}`}>{value ?? '—'}</span>
    </div>
  );
}

export default function CognitiveAssetResolveDrawer({ assetId, assetClass, onClose }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [state, setState] = useState<State>({ kind: 'idle' });

  /** TASK-009：按资产类分流——DECISION_BASIS 走独立只读端点；其余走 assets resolve 前缀路由。 */
  const run = useCallback(async (id: string) => {
    setState({ kind: 'loading' });
    const route = resolveRouteFor(assetClass);
    try {
      if (route === 'decision-basis') {
        const raw = await fetchDecisionBasisDetail(id);
        const data = projectDecisionBasisDetail(raw) as unknown as CognitiveAssetResolution;
        setState({ kind: 'ok', data, decision: data as unknown as Record<string, unknown> });
      } else {
        // route null（未传 assetClass 的旧调用方）→ 交给后端前缀解析（bel/hyp/mod）；
        // 未知资产类由后端按前缀判定，非法前缀 400 如实呈现
        const data = await resolveCognitiveAsset(id);
        setState({ kind: 'ok', data });
      }
    } catch (e) {
      if (isCognitiveApiError(e)) {
        setState({ kind: 'error', code: e.code, status: e.status, message: e.message, traceId: e.traceId });
      } else {
        setState({ kind: 'error', code: 'NETWORK', status: 0, message: e instanceof Error ? e.message : String(e) });
      }
    }
  }, [assetClass]);

  useEffect(() => {
    if (assetId) void run(assetId);
    else setState({ kind: 'idle' });
  }, [assetId, run]);

  if (!assetId) return null;

  const isEngineDown = state.kind === 'error' && (state.code === 'ENGINE_DISABLED' || state.code === 'SCHEMA_NOT_READY');

  return (
    <aside
      className={`fixed right-0 top-0 h-full w-full sm:w-96 z-40 border-l flex flex-col ${styles.cardBorder} ${styles.cardBg} ${styles.cardText}`}

      role="dialog"
      aria-label={t('knowledge.cognitiveAsset.drawer_title')}
    >
      <div className={`h-12 flex items-center justify-between px-4 border-b ${styles.cardBorder}`}>
        <span className="text-xs font-semibold">{t('knowledge.cognitiveAsset.drawer_title')}</span>
        <button type="button" onClick={onClose} className="p-1 rounded hover:opacity-70 cursor-pointer" aria-label={t('common.close') || 'close'}>
          <X className="w-4 h-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto p-4 flex flex-col gap-4 text-xs">
        {state.kind === 'loading' && (
          <div className="flex items-center gap-2 opacity-60">
            <Loader2 className="w-4 h-4 animate-spin" />{t('knowledge.cognitiveAsset.drawer_loading')}
          </div>
        )}

        {state.kind === 'error' && (
          <div className={`rounded-md border p-3 flex flex-col gap-2 ${styles.warningBorder} ${styles.warningBg} ${styles.warningText}`}>
            <div className="flex items-center gap-2">
              <AlertTriangle className="w-4 h-4" />
              <span>{isEngineDown ? t('knowledge.cognitiveAsset.engine_unavailable') : t('knowledge.cognitiveAsset.resolve_failed')}</span>
            </div>
            <div className="opacity-70 break-words">{state.message}</div>
            {state.traceId && (
              <div className="font-mono text-[10px] opacity-60 break-all">traceId: {state.traceId}</div>
            )}
            <button
              type="button"
              onClick={() => void run(assetId)}
              className={`inline-flex items-center gap-1.5 self-start px-2.5 py-1 rounded border text-[11px] cursor-pointer ${styles.cardBorder} ${styles.cardText}`}

            >
              <RefreshCw className="w-3 h-3" />{t('knowledge.cognitiveAsset.retry')}
            </button>
          </div>
        )}

        {state.kind === 'ok' && (
          <>
            <div className="grid grid-cols-2 gap-3">
              <Field label={t('knowledge.cognitiveAsset.field_assetId')} value={state.data.assetId} />
              <Field
                label={t('knowledge.cognitiveAsset.field_class')}
                value={t(`knowledge.cognitiveAsset.class.${state.data.assetClass}`) || state.data.assetClass}
              />
              <Field
                label={t('knowledge.cognitiveAsset.field_lifecycle')}
                value={
                  state.data.lifecycleState
                    ? assetStatusLabelKey(state.data.lifecycleState)
                      ? t(assetStatusLabelKey(state.data.lifecycleState) as string) || state.data.lifecycleState
                      : state.data.lifecycleState
                    : t('knowledge.cognitiveAsset.lifecycle_legacy')
                }
              />
              <Field
                label={t('knowledge.cognitiveAsset.field_lifecycle_source')}
                value={state.data.lifecycleSource}
              />
            </div>

            {state.data.legacyStatus && !state.data.lifecycleState && (
              <Field label={t('knowledge.cognitiveAsset.field_legacy_status')} value={state.data.legacyStatus} />
            )}

            {state.data.assetClass === 'BELIEF' && (
              <div className={`rounded-md border p-3 flex flex-col gap-3 ${styles.cardBorder}`}>
                <div className="text-[10px] uppercase tracking-wider opacity-50">{t('knowledge.cognitiveAsset.confidence_title')}</div>
                <div className="grid grid-cols-2 gap-3">
                  <Field
                    label={t('knowledge.cognitiveAsset.field_probability')}
                    value={state.data.confidenceProbability !== null && state.data.confidenceProbability !== undefined
                      ? state.data.confidenceProbability.toFixed(4)
                      : '—'}
                  />
                  <Field
                    label={t('knowledge.cognitiveAsset.field_prob_kind')}
                    value={
                      probKindLabelKey(state.data.confidenceKind ?? null)
                        ? t(probKindLabelKey(state.data.confidenceKind ?? null) as string) || state.data.confidenceKind
                        : (state.data.confidenceKind ?? '—')
                    }
                  />
                </div>
                {isUncalibratedKind(state.data.confidenceKind ?? null) && (
                  <div className={`flex items-center gap-1.5 text-[11px] ${styles.warningText}`}>
                    <AlertTriangle className="w-3 h-3" />{t('knowledge.cognitiveAsset.uncalibrated_warn')}
                  </div>
                )}
                {isLegacyKind(state.data.confidenceKind ?? null) && (
                  <div className="text-[11px] opacity-60">{t('knowledge.cognitiveAsset.legacy_kind_note')}</div>
                )}
                {state.data.calibrationRef && (
                  <Field label={t('knowledge.cognitiveAsset.field_calibration_ref')} value={state.data.calibrationRef} />
                )}
              </div>
            )}

            {/* TASK-009/010：证据与适用条件（信念证据链/反证/范围；验收②） */}
            {state.data.assetClass === 'BELIEF' && (
              <div className={`rounded-md border p-3 flex flex-col gap-3 ${styles.cardBorder}`}>
                <div className="text-[10px] uppercase tracking-wider opacity-50">
                  {t('knowledge.cognitiveAsset.evidence_title')}
                </div>
                <div className="grid grid-cols-2 gap-3">
                  <Field label={t('knowledge.cognitiveAsset.field_scope_ref')} value={state.data.scopeRef ?? '—'} />
                  <Field label={t('knowledge.cognitiveAsset.field_as_of')} value={state.data.asOfTime ?? '—'} />
                  <Field label={t('knowledge.cognitiveAsset.field_subject')}
                    value={state.data.subjectType
                      ? `${state.data.subjectType}${state.data.subjectId ? ' · ' + state.data.subjectId : ''}`
                      : '—'} />
                  <Field label={t('knowledge.cognitiveAsset.field_model_ref')} value={state.data.modelRef ?? '—'} />
                </div>
                <Field
                  label={t('knowledge.cognitiveAsset.field_last_evidence')}
                  value={state.data.lastEvidence
                    ? String((state.data.lastEvidence as Record<string, unknown>).evidence_code
                        ?? (state.data.lastEvidence as Record<string, unknown>).source_ref
                        ?? state.data.lastEvidenceId ?? '—')
                    : (state.data.lastEvidenceId ?? '—')}
                />
                <Field
                  label={t('knowledge.cognitiveAsset.field_refuting')}
                  value={`${state.data.refutingCount ?? (state.data.refutingEvidences?.length ?? 0)}`}
                />
                {(state.data.refutingEvidences ?? []).length > 0 && (
                  <ul className="space-y-1">
                    {(state.data.refutingEvidences ?? []).map((e, i) => (
                      <li key={String((e as Record<string, unknown>).id ?? i)}
                          className={`text-[11px] flex justify-between gap-2 ${styles.dangerText}`}>
                        <span className="font-mono truncate">
                          {String((e as Record<string, unknown>).evidence_code ?? (e as Record<string, unknown>).id ?? '')}
                        </span>
                        <span className="opacity-70">{String((e as Record<string, unknown>).status ?? '')}</span>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )}

            {/* TASK-009：决策依据段（DECISION_BASIS 专属；只读投影自 /decision-basis/{id}） */}
            {state.data.assetClass === 'DECISION_BASIS' && (
              <div className={`rounded-md border p-3 flex flex-col gap-3 ${styles.cardBorder}`}>
                <div className="text-[10px] uppercase tracking-wider opacity-50">
                  {t('knowledge.cognitiveAsset.decision_section')}
                </div>
                <div className="grid grid-cols-2 gap-3">
                  <Field label={t('knowledge.cognitiveAsset.field_decision_category')}
                    value={String((state.data as unknown as Record<string, unknown>).category ?? '—')} />
                  <Field label={t('knowledge.cognitiveAsset.field_decision_maker')}
                    value={String((state.data as unknown as Record<string, unknown>).decisionMaker ?? '—')} />
                </div>
                <Field label={t('knowledge.cognitiveAsset.field_decision_scenario')}
                  value={String((state.data as unknown as Record<string, unknown>).scenario ?? '—')} />
                <Field label={t('knowledge.cognitiveAsset.field_decision_reasoning')}
                  value={String((state.data as unknown as Record<string, unknown>).reasoning ?? '—')} />
                <Field label={t('knowledge.cognitiveAsset.field_decision_outcome')}
                  value={String((state.data as unknown as Record<string, unknown>).outcome ?? '—')} />
                <div className="grid grid-cols-2 gap-3">
                  <Field label={t('knowledge.cognitiveAsset.field_approvals')}
                    value={String(((state.data as unknown as Record<string, unknown>).approvals as unknown[] | undefined)?.length ?? 0)} />
                  <Field label={t('knowledge.cognitiveAsset.field_precedents')}
                    value={String(((state.data as unknown as Record<string, unknown>).precedents as unknown[] | undefined)?.length ?? 0)} />
                </div>
              </div>
            )}

            <div className={`border-t pt-3 flex flex-col gap-3 ${styles.cardBorder}`}>
              <Field label={t('knowledge.cognitiveAsset.field_objectKey')} value={state.data.objectKey} />
              {/* TASK-009：来源追踪（scenario/mind 服务端原值；缺省如实显示「—」，不伪造跳转） */}
              <div className="grid grid-cols-2 gap-3">
                <Field label={t('knowledge.cognitiveAsset.field_source_scenario')}
                  value={state.data.sourceScenarioId ?? '—'} />
                <Field label={t('knowledge.cognitiveAsset.field_source_mind')}
                  value={state.data.sourceMindId ?? '—'} />
              </div>
            </div>

            {/* TASK-009：使用记录（资产被引用/候选变更轨迹；空表如实呈现） */}
            <div className={`border-t pt-3 flex flex-col gap-2 ${styles.cardBorder}`}>
              <div className="flex items-center justify-between">
                <span className="text-[10px] uppercase tracking-wider opacity-50">
                  {t('knowledge.cognitiveAsset.usage_section')}
                </span>
                <span className="text-[10px] opacity-60">
                  {t('knowledge.cognitiveAsset.usage_count')}: {state.data.usageRecordCount ?? 0}
                </span>
              </div>
              {(state.data.usageRecords ?? []).length === 0 ? (
                <span className="text-[11px] opacity-50">{t('knowledge.cognitiveAsset.usage_empty')}</span>
              ) : (
                <ul className="space-y-1">
                  {(state.data.usageRecords ?? []).map((u, i) => (
                    <li key={String((u as Record<string, unknown>).id ?? i)}
                        className={`text-[11px] flex justify-between gap-2 ${styles.cardTextMuted}`}>
                      <span className="font-mono truncate">
                        {String((u as Record<string, unknown>).id ?? '')}
                      </span>
                      <span className="opacity-70">
                        {String((u as Record<string, unknown>).target_type ?? '')} · {String((u as Record<string, unknown>).status ?? '')}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </div>

            <p className="text-[10px] opacity-50 leading-relaxed">{t('knowledge.cognitiveAsset.readonly_note')}</p>
          </>
        )}
      </div>
    </aside>
  );
}
