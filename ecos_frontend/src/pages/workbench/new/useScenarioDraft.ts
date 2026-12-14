/**
 * useScenarioDraft — 新建场景四步向导的创建与增量保存（2026-12-11 批）。
 *
 * <p>创建时机（用户裁决）：第 1 步「下一步」即 POST 创建 DRAFT，后续步骤用真实 id
 * PUT definition 增量保存，第 4 步才能真实调 prewarm 构建上下文。</p>
 *
 * <p>保存语义与定义页同源：bindings 为<b>全量替换</b>，必须带全部 {@link ALL_GROUP_KEYS}
 * （含向导无入口的 securityPolicies/interfaces，防「无入口」变「清数据」）；
 * contextConfig（心智模型 + runParams）只增不改地并入 blueprint.scope。</p>
 */
import { useCallback, useRef, useState } from 'react';
import { apiFetchData } from '../../../api';
import { WORKSPACE_SCENARIOS_BASE } from '../../../services/scenarioActionClient';
import { saveScenarioDefinition } from '../../../services/scenarioDefinitionClient';
import {
  ALL_GROUP_KEYS,
  BINDING_TYPE_BY_GROUP,
  emptyBindingState,
  type BindingGroupKey,
} from '../[scenarioId]/definition/bindingOptions';

/** 第 1 步表单（与 ScenarioSaveDTO 对齐的最小集）。 */
export interface BasicInfo {
  name: string;
  department: string;
  businessGoal: string;
  priority: string;
  /** 描述（定义页第 1 步扩展字段；新建向导不填） */
  description?: string;
  /** 成功标准（逐行文本；定义页扩展字段；新建向导不填） */
  successCriteriaText?: string;
}

/** 第 3 步参数行（value 为空的行保存时剔除）。 */
export interface RunParamRow {
  name: string;
  value: string;
  description: string;
}

/** 第 3 步选择结果。 */
export interface ExecutorConfig {
  type: 'MENTAL_MODEL';
  code: string;
  name: string;
  pipelineId: string;
  runParams: RunParamRow[];
}

export interface ScenarioDraft {
  scenarioId: string | null;
  alreadyExisted: boolean;
  basic: BasicInfo;
  bindings: Record<BindingGroupKey, string[]>;
  executor: ExecutorConfig | null;
  basicSaved: boolean;
  knowledgeSaved: boolean;
  executorSaved: boolean;
}

const DEFAULT_BASIC: BasicInfo = {
  name: '', department: '', businessGoal: '', priority: 'MEDIUM',
  description: '', successCriteriaText: '',
};

export function initialDraft(): ScenarioDraft {
  return {
    scenarioId: null,
    alreadyExisted: false,
    basic: { ...DEFAULT_BASIC },
    bindings: emptyBindingState(),
    executor: null,
    basicSaved: false,
    knowledgeSaved: false,
    executorSaved: false,
  };
}

/** 绑定数组 → 后端 bindings 载荷（全量键集，未绑定组为空数组）。 */
function bindingsPayload(bindings: Record<BindingGroupKey, string[]>): Array<Record<string, string>> {
  return ALL_GROUP_KEYS.flatMap((key) =>
    (bindings[key] ?? []).map((target) => ({
      bindingType: BINDING_TYPE_BY_GROUP[key],
      targetRef: target,
      targetId: target,
    })),
  );
}

/** 参数行 → contextConfig.runParams（{name:{value,description}}；空值行剔除）。 */
function runParamsPayload(rows: RunParamRow[]): Record<string, { value: string; description: string }> {
  const out: Record<string, { value: string; description: string }> = {};
  for (const row of rows) {
    const name = row.name.trim();
    if (!name || !row.value.trim()) continue;
    out[name] = { value: row.value.trim(), description: row.description.trim() };
  }
  return out;
}

export function useScenarioDraft() {
  const [draft, setDraft] = useState<ScenarioDraft>(initialDraft);
  const draftRef = useRef(draft);
  draftRef.current = draft;

  const patch = useCallback((p: Partial<ScenarioDraft>) => {
    setDraft((prev) => ({ ...prev, ...p }));
  }, []);

  /**
   * 保存定义到已创建的场景（第 2/3/4 步共用）。
   * @param extra 额外并入 contextConfig 的键（如 executor）
   */
  const saveDefinition = useCallback(async () => {
    const d = draftRef.current;
    if (!d.scenarioId) throw new Error('scenarioId missing');
    const contextConfig: Record<string, unknown> = {};
    if (d.executor && d.executor.code) {
      contextConfig.executor = { type: d.executor.type, code: d.executor.code };
      contextConfig.runParams = runParamsPayload(d.executor.runParams);
    }
    const payload: Record<string, unknown> = {
      name: d.basic.name.trim(),
      department: d.basic.department.trim() || undefined,
      businessGoal: d.basic.businessGoal.trim() || undefined,
      priority: d.basic.priority,
      bindings: bindingsPayload(d.bindings),
      ...(Object.keys(contextConfig).length > 0 ? { contextConfig } : {}),
    };
    // 定义页扩展字段（新建向导为空 → 不发，行为不变）
    const desc = d.basic.description?.trim();
    if (desc) payload.description = desc;
    const criteria = (d.basic.successCriteriaText ?? '').split('\n').map((s) => s.trim()).filter(Boolean);
    if (criteria.length > 0) payload.successCriteria = criteria;
    return saveScenarioDefinition(d.scenarioId, payload);
  }, []);

  return { draft, draftRef, patch, saveDefinition };
}

/** 第 1 步创建：POST 场景集合（成功返回真实 id；失败原样抛错，不造本地 id）。 */
export async function createDraftScenario(basic: BasicInfo): Promise<{ id: string }> {
  const name = basic.name.trim();
  if (!name) throw new Error('name required');
  const created = await apiFetchData<{ id?: string; name?: string }>(WORKSPACE_SCENARIOS_BASE, {
    method: 'POST',
    body: JSON.stringify({
      name,
      department: basic.department.trim() || undefined,
      businessGoal: basic.businessGoal.trim() || undefined,
      priority: basic.priority,
    }),
  });
  if (!created?.id) {
    throw new Error('创建成功但响应缺 id（契约异常）');
  }
  return { id: created.id };
}
