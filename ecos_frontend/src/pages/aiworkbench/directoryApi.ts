/**
 * directoryApi — 逻辑编排属性面板的目录取数单源（2026-12-21 属性面板重构批）。
 *
 * <p>三张真实目录（读写两端同源）：
 * <ul>
 *   <li>工具目录 {@code GET /api/v1/agent/tools}（AgentToolController.listAll，含 schema）；
 *       {@code /{name}} 为 describe 完整契约，驱动 tool 节点参数表单。</li>
 *   <li>本体对象类型 {@code GET /api/v1/ontology/objects}（与执行器 ontologyNode 消费的是
 *       同一端点 —— OntologyEntityVO{id,code,name,entityType}，天然对齐）。</li>
 *   <li>本体域 {@code GET /api/v1/ontology/domains}（approval.domainCode 下拉）。</li>
 * </ul>
 * 模型目录不走本文件：`models` 已作为 prop 传入 LogicView（aiworkbench/index.tsx 加载）。</p>
 *
 * <p>取数失败一律抛错（由面板降级为自由文本 + 提示），禁伪装空目录。
 * @license Apache-2.0
 */
import { apiFetchData } from '../../api';
import { API_BASE } from '../../services/httpClient';
import { fetchWorkbenchDomains } from '../../services/ontology/ontologyDomainApi';

/** 工具参数定义（后端 ToolSchema.ParamDef 投影；目录端点为数组形态）。 */
export interface ToolParamDef {
  name: string;
  type?: string;
  required?: boolean;
  defaultValue?: unknown;
  description?: string;
  enumValues?: string[];
}

/** 工具目录项（后端 ToolExecutionVO 投影；parameters 为 ParamDef[]）。 */
export interface AgentToolCatalogItem {
  name: string;
  description?: string;
  parameters?: ToolParamDef[];
  functionCallSchema?: Record<string, unknown>;
}

/** 工具目录 — GET /api/v1/agent/tools */
export async function fetchAgentTools(): Promise<AgentToolCatalogItem[]> {
  const rows = await apiFetchData<AgentToolCatalogItem[]>(`${API_BASE}/v1/agent/tools`);
  return Array.isArray(rows) ? rows.filter((r) => r && r.name) : [];
}

/** 单工具契约（executionSchema 面）— GET /api/v1/agent/tools/{name} */
export async function describeAgentTool(name: string): Promise<AgentToolCatalogItem | null> {
  const resp = await apiFetchData<{ executionSchema?: AgentToolCatalogItem | null } | null>(
    `${API_BASE}/v1/agent/tools/${encodeURIComponent(name)}`,
  );
  return resp?.executionSchema ?? null;
}

/** 本体对象类型目录项（OntologyEntityVO 子集）。 */
export interface OntologyObjectTypeItem {
  id: string;
  code?: string;
  name?: string;
  entityType?: string;
}

/** 本体对象类型目录 — GET /api/v1/ontology/objects */
export async function fetchOntologyObjectTypes(): Promise<OntologyObjectTypeItem[]> {
  const rows = await apiFetchData<OntologyObjectTypeItem[]>(`${API_BASE}/v1/ontology/objects`);
  return Array.isArray(rows) ? rows.filter((r) => r && r.id) : [];
}

/** 本体域目录项。 */
export interface OntologyDomainItem {
  id: string;
  code?: string;
  name?: string;
}

/** 本体域目录 — 复用既有属主 `services/ontology/ontologyDomainApi.fetchWorkbenchDomains`
 *  （`/v1/ontology/domains` 族根构造方必须唯一，见 urlFamilyDualFormRatchet D-B5-40）。 */
export async function fetchOntologyDomains(): Promise<OntologyDomainItem[]> {
  const rows = await fetchWorkbenchDomains();
  return Array.isArray(rows) ? rows.filter((r) => r && r.id) : [];
}
