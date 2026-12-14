/**
 * useDefinitionWizard — 场景定义页四步向导的编辑态（2026-12-12 批）。
 *
 * <p>与新建向导共用同一份 {@link ScenarioDraft} 形状与 Step 组件；差异只在数据来源：
 * 场景已存在，从 {@code GET /scenarios/{id}/definition} 回填，保存走 PUT。
 * 「下一步」即落盘（静默 PUT），任何步骤底栏也可显式「保存」。</p>
 *
 * <p>回填口径（均已核实）：
 * <ul>
 *   <li>bindings：后端按组键分组（BINDING_ENDPOINTS 反查），键名与前端 BindingGroupKey 一致；
 *       10 键全量回填，含无编辑入口的 datasets/pipelines/aiAgents/securityPolicies/interfaces——
 *       保存是<b>全量替换</b>语义，漏一组即清空该组。</li>
 *   <li>executor/runParams：来自最新版本 {@code scope.contextConfig}（toVO 已返回 scope）；
 *       只回填 code 与参数行，模型名/流程图由 StepMentalModel 按 code 查目录得到。</li>
 *   <li>成功标准：DRAFT 版本优先，否则取最大 version（与旧 DefinitionTab 同口径）。</li>
 *   <li>budget：无 UI，但读取后随保存回传，避免「无入口」变「清数据」。</li>
 * </ul>
 */
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { MutableRefObject } from 'react';
import type { DefinitionVO, DefinitionVersionVO } from '../../../../services/scenarioDefinitionClient';
import { publishScenarioDefinition, saveScenarioDefinition } from '../../../../services/scenarioDefinitionClient';
import { showToastGlobal } from '../../../../components/common/Toast';
import { useLanguage } from '../../../../components/LanguageContext';
import { ALL_GROUP_KEYS, BINDING_TYPE_BY_GROUP, emptyBindingState, type BindingGroupKey } from './bindingOptions';
import type { ExecutorConfig, RunParamRow, ScenarioDraft } from '../../new/useScenarioDraft';

/** 绑定候选聚合面回传的组键 → 值数组（缺键即空）。 */
function safeMap(def: DefinitionVO | null): Record<string, string[]> {
  const raw = def?.bindings;
  return raw && typeof raw === 'object' ? (raw as Record<string, string[]>) : {};
}

/** 成功标准来源版本：DRAFT 优先，否则最大 version。 */
function criteriaVersion(versions: DefinitionVersionVO[]): DefinitionVersionVO | null {
  const drafts = versions.filter((v) => String(v.status ?? '').toUpperCase() === 'DRAFT');
  const pool = drafts.length > 0 ? drafts : versions;
  if (pool.length === 0) return null;
  return pool.reduce((a, b) => (Number(b.version) > Number(a.version) ? b : a));
}

/** scope.contextConfig → ExecutorConfig（缺失即 null）。 */
function executorOf(def: DefinitionVO | null): ExecutorConfig | null {
  const latest = criteriaVersion(def?.versions ?? []) as unknown as
    | { scope?: Record<string, unknown> }
    | null;
  const cfg = latest?.scope?.contextConfig;
  if (!cfg || typeof cfg !== 'object') return null;
  const cfgMap = cfg as Record<string, unknown>;
  const exec = cfgMap.executor;
  const code = exec && typeof exec === 'object' ? String((exec as Record<string, unknown>).code ?? '') : '';
  if (!code) return null;
  const runParams: RunParamRow[] = [];
  const rp = cfgMap.runParams;
  if (rp && typeof rp === 'object' && !Array.isArray(rp)) {
    Object.entries(rp as Record<string, unknown>).forEach(([name, v]) => {
      if (v && typeof v === 'object' && 'value' in (v as Record<string, unknown>)) {
        const row = v as Record<string, unknown>;
        runParams.push({ name, value: String(row.value ?? ''), description: String(row.description ?? '') });
      } else {
        runParams.push({ name, value: String(v ?? ''), description: '' });
      }
    });
  }
  return { type: 'MENTAL_MODEL', code, name: '', pipelineId: '', runParams };
}

/** definition → ScenarioDraft（编辑态初始快照）。 */
export function draftFromDefinition(def: DefinitionVO | null): { draft: ScenarioDraft; budget: string } {
  const scenario = (def?.scenario ?? {}) as Record<string, unknown>;
  const field = (k: string): string => (scenario[k] == null ? '' : String(scenario[k]));
  const criteria = criteriaVersion(def?.versions ?? [])?.successCriteria;
  const bindings = emptyBindingState();
  const grouped = safeMap(def);
  ALL_GROUP_KEYS.forEach((k) => {
    const arr = grouped[k];
    bindings[k] = Array.isArray(arr) ? [...arr] : [];
  });
  return {
    draft: {
      scenarioId: field('id') || null,
      alreadyExisted: true,
      basic: {
        name: field('name'),
        department: field('department'),
        businessGoal: field('businessGoal'),
        priority: field('priority') || 'MEDIUM',
        description: field('description'),
        successCriteriaText: Array.isArray(criteria) ? criteria.join('\n') : '',
      },
      bindings,
      executor: executorOf(def),
      basicSaved: true,
      knowledgeSaved: true,
      executorSaved: true,
    },
    budget: field('budget'),
  };
}

/** 定义保存载荷（provider 版本：支持 budget 回传）。 */
function buildPayload(draft: ScenarioDraft, budget: string): Record<string, unknown> {
  const payload: Record<string, unknown> = {
    name: draft.basic.name.trim(),
    department: draft.basic.department.trim() || undefined,
    businessGoal: draft.basic.businessGoal.trim() || undefined,
    priority: draft.basic.priority,
    bindings: ALL_GROUP_KEYS.flatMap((key: BindingGroupKey) =>
      (draft.bindings[key] ?? []).map((target) => ({
        bindingType: BINDING_TYPE_BY_GROUP[key],
        targetRef: target,
        targetId: target,
      })),
    ),
  };
  const desc = draft.basic.description?.trim();
  if (desc) payload.description = desc;
  const criteria = (draft.basic.successCriteriaText ?? '').split('\n').map((s) => s.trim()).filter(Boolean);
  if (criteria.length > 0) payload.successCriteria = criteria;
  if (budget.trim()) payload.budget = budget.trim();
  const contextConfig: Record<string, unknown> = {};
  if (draft.executor?.code) {
    contextConfig.executor = { type: draft.executor.type, code: draft.executor.code };
    const rp: Record<string, { value: string; description: string }> = {};
    (draft.executor.runParams ?? []).forEach((row) => {
      const name = row.name.trim();
      if (name && row.value.trim()) rp[name] = { value: row.value.trim(), description: row.description.trim() };
    });
    contextConfig.runParams = rp;
  }
  if (Object.keys(contextConfig).length > 0) payload.contextConfig = contextConfig;
  return payload;
}

/** 发布就绪项（与旧 DefinitionWizardNav.ReadinessItem 同形，避免旧组件耦合）。 */
export interface ReadinessItemLike {
  key: string;
  labelKey: string;
  done: boolean;
  blocking: boolean;
}

export interface UseDefinitionWizard {
  draft: ScenarioDraft;
  draftRef: MutableRefObject<ScenarioDraft>;
  budget: string;
  patch: (p: Partial<ScenarioDraft>) => void;
  setBudget: (b: string) => void;
  save: () => Promise<boolean>;
  publish: () => Promise<boolean>;
  saving: boolean;
  publishing: boolean;
  /** 是否有未落盘改动（用于离开提示） */
  dirty: boolean;
  error: string | null;
  clearError: () => void;
  /** 发布就绪清单（仅名称阻断；与旧定义页口径逐字一致） */
  readiness: ReadinessItemLike[];
  /** 发布是否就绪（无阻断项且非发布中） */
  publishReady: boolean;
}

export function useDefinitionWizard(
  scenarioId: string,
  definition: DefinitionVO | null,
  onSaved: (d: DefinitionVO) => void,
  onPublished: (d: DefinitionVO) => void,
): UseDefinitionWizard {
  const { t } = useLanguage();
  const initial = useMemo(() => draftFromDefinition(definition), [definition]);
  const [draft, setDraft] = useState<ScenarioDraft>(initial.draft);
  const [budget, setBudget] = useState(initial.budget);
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const budgetRef = useRef(budget);
  budgetRef.current = budget;

  // definition 变化（首次加载/保存回读/发布回读）重铺编辑态
  useEffect(() => {
    setDraft(initial.draft);
    setBudget(initial.budget);
    setDirty(false);
  }, [initial]);

  const patch = useCallback((p: Partial<ScenarioDraft>) => {
    setDraft((prev) => ({ ...prev, ...p }));
    setDirty(true);
  }, []);

  const patchBudget = useCallback((b: string) => {
    setBudget(b);
    setDirty(true);
  }, []);

  const errText = useCallback((e: unknown): string => {
    const err = e as { message?: string; traceId?: string };
    const base = err?.message || String(e);
    return err?.traceId ? `${base} (traceId: ${err.traceId})` : base;
  }, []);

  const save = useCallback(async (): Promise<boolean> => {
    const d = draftRef.current;
    if (!d.scenarioId) return false;
    setSaving(true);
    setError(null);
    try {
      const result = await saveScenarioDefinition(d.scenarioId, buildPayload(d, budgetRef.current));
      onSaved(result);
      setDirty(false);
      showToastGlobal('success', t('workspace.def.save_ok'));
      return true;
    } catch (e) {
      setError(errText(e));
      return false;
    } finally {
      setSaving(false);
    }
  }, [onSaved, errText, t]);

  const publish = useCallback(async (): Promise<boolean> => {
    const d = draftRef.current;
    if (!d.scenarioId) return false;
    setPublishing(true);
    setError(null);
    try {
      const saved = await saveScenarioDefinition(d.scenarioId, buildPayload(d, budgetRef.current));
      onSaved(saved);
      setDirty(false);
      const result = await publishScenarioDefinition(d.scenarioId, { approvalRequired: false });
      onPublished(result);
      showToastGlobal('success', t('workspace.def.publish_ok', { version: result.releasedVersion ?? '' }));
      return true;
    } catch (e) {
      setError(errText(e));
      return false;
    } finally {
      setPublishing(false);
    }
  }, [onSaved, onPublished, errText, t]);

  const readiness = useMemo<ReadinessItemLike[]>(() => {
    const criteriaCount = (draft.basic.successCriteriaText ?? '')
      .split('\n').map((s) => s.trim()).filter(Boolean).length;
    const totalBound = ALL_GROUP_KEYS.reduce((n, k) => n + (draft.bindings[k]?.length ?? 0), 0);
    const missing = definition?.upstream?.missingEdges ?? [];
    return [
      { key: 'name', labelKey: 'workspace.def.readiness.name', done: draft.basic.name.trim().length > 0, blocking: true },
      { key: 'criteria', labelKey: 'workspace.def.readiness.criteria', done: criteriaCount > 0, blocking: false },
      { key: 'assets', labelKey: 'workspace.def.readiness.assets', done: totalBound > 0, blocking: false },
      { key: 'upstream', labelKey: 'workspace.def.readiness.upstream', done: missing.length === 0, blocking: false },
    ];
  }, [draft.basic.name, draft.basic.successCriteriaText, draft.bindings, definition]);

  const publishReady = useMemo(
    () => readiness.every((r) => !r.blocking || r.done) && !publishing,
    [readiness, publishing],
  );

  return {
    draft, draftRef, budget, patch, setBudget: patchBudget, save, publish,
    saving, publishing, dirty, error, clearError: () => setError(null),
    readiness, publishReady,
  };
}

/** 场景 id 兜底（definition 尚未加载时用路由参数）。 */
export function useScenarioIdForWizard(scenarioId: string, draft: ScenarioDraft): string {
  return draft.scenarioId || scenarioId;
}
