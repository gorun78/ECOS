/**
 * 本体工作台视图对象 API — interface / shared_property / function 三类通用 CRUD。
 *
 * 后端载体：`OntologyWorkbenchObjectController`（Wave B-5 T7），
 * 表 `ecos_ontology.ecos_ontology_workbench_object`，`definition_json` 承载各类差异字段。
 * 端点族根单源复用 `ECOS_ONTOLOGIES_BASE`（禁止另写 `/v1/ecos/ontologies` 字面量）。
 *
 * 映射口径：
 *   - VO.code ↔ 前端 apiName；VO.name ↔ displayName；
 *   - interface:       definition = { properties: InterfaceProperty[] }
 *   - shared_property: definition = { dataType: PropertyDataType }
 *   - function:        definition = { returnType, returnObjectTypeId, parameters, code, associatedObjectType }
 *
 * @license Apache-2.0
 */

import { apiFetchData } from "../../api";
import { ECOS_ONTOLOGIES_BASE, DEFAULT_ONTOLOGY_ID } from "./ontologyModelApi";
import type {
  InterfaceType,
  InterfaceProperty,
  SharedProperty,
  FunctionType,
  FunctionParameter,
  PropertyDataType,
} from "../../types/ontology";

/** 三类视图对象类型（与后端 OBJECT_TYPES 白名单交集；action 走专用端点、dataset 只读） */
export type WorkbenchObjectType = "interface" | "shared_property" | "function";

/** 后端 OntologyWorkbenchObjectVO */
export interface WorkbenchObjectVO {
  id: string;
  ontologyId?: string;
  objectType: string;
  code: string;
  name: string;
  description?: string;
  definition?: Record<string, unknown> | null;
  status?: string;
  createTime?: string;
  updateTime?: string;
}

/** 后端 OntologyWorkbenchObjectSaveDTO */
export interface WorkbenchObjectPayload {
  objectType: WorkbenchObjectType;
  code: string;
  name: string;
  description?: string;
  definition?: Record<string, unknown>;
}

const objectsPath = (ontologyId: string) =>
  `${ECOS_ONTOLOGIES_BASE}/${encodeURIComponent(ontologyId)}/objects`;

const objectPath = (ontologyId: string, id: string) =>
  `${objectsPath(ontologyId)}/${encodeURIComponent(id)}`;

// ================================================================
// VO ↔ 前端类型映射（纯函数，供单测）
// ================================================================

/** VO → InterfaceType */
export function fromWorkbenchInterfaceVO(vo: WorkbenchObjectVO): InterfaceType {
  const props = Array.isArray(vo.definition?.properties)
    ? (vo.definition!.properties as InterfaceProperty[])
    : [];
  return {
    id: String(vo.id),
    displayName: vo.name || vo.code || "",
    apiName: vo.code || "",
    description: vo.description || "",
    properties: props,
  };
}

/** InterfaceType → 提交体 */
export function toInterfacePayload(intf: InterfaceType): WorkbenchObjectPayload {
  return {
    objectType: "interface",
    code: intf.apiName,
    name: intf.displayName,
    description: intf.description,
    definition: { properties: intf.properties },
  };
}

/** VO → SharedProperty */
export function fromWorkbenchSharedPropertyVO(vo: WorkbenchObjectVO): SharedProperty {
  const rawType = vo.definition?.dataType;
  return {
    id: String(vo.id),
    displayName: vo.name || vo.code || "",
    apiName: vo.code || "",
    dataType: (rawType ? String(rawType) : "string") as PropertyDataType,
    description: vo.description || "",
  };
}

/** SharedProperty → 提交体 */
export function toSharedPropertyPayload(sp: SharedProperty): WorkbenchObjectPayload {
  return {
    objectType: "shared_property",
    code: sp.apiName,
    name: sp.displayName,
    description: sp.description,
    definition: { dataType: sp.dataType },
  };
}

/** VO → FunctionType */
export function fromWorkbenchFunctionVO(vo: WorkbenchObjectVO): FunctionType {
  const def = vo.definition ?? {};
  return {
    id: String(vo.id),
    displayName: vo.name || vo.code || "",
    apiName: vo.code || "",
    description: vo.description || "",
    returnType: def.returnType ? String(def.returnType) : "string",
    returnObjectTypeId: def.returnObjectTypeId ? String(def.returnObjectTypeId) : undefined,
    parameters: Array.isArray(def.parameters) ? (def.parameters as FunctionParameter[]) : [],
    code: def.code ? String(def.code) : "",
    associatedObjectType: def.associatedObjectType ? String(def.associatedObjectType) : undefined,
  };
}

/** FunctionType → 提交体（源码落 definition.code，与 VO.code/apiName 语义不同） */
export function toFunctionPayload(fn: FunctionType): WorkbenchObjectPayload {
  const definition: Record<string, unknown> = {
    returnType: fn.returnType,
    parameters: fn.parameters,
    code: fn.code,
  };
  if (fn.returnObjectTypeId) definition.returnObjectTypeId = fn.returnObjectTypeId;
  if (fn.associatedObjectType) definition.associatedObjectType = fn.associatedObjectType;
  return {
    objectType: "function",
    code: fn.apiName,
    name: fn.displayName,
    description: fn.description,
    definition,
  };
}

// ================================================================
// CRUD
// ================================================================

/** 列出指定类型的视图对象 */
export async function fetchWorkbenchObjects<T extends WorkbenchObjectType>(
  type: T,
  ontologyId: string = DEFAULT_ONTOLOGY_ID,
): Promise<WorkbenchObjectVO[]> {
  return apiFetchData<WorkbenchObjectVO[]>(`${objectsPath(ontologyId)}?type=${type}`);
}

/** 创建视图对象 */
export async function createWorkbenchObject(
  payload: WorkbenchObjectPayload,
  ontologyId: string = DEFAULT_ONTOLOGY_ID,
): Promise<WorkbenchObjectVO> {
  return apiFetchData<WorkbenchObjectVO>(objectsPath(ontologyId), {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

/** 更新视图对象（按 fileId 保存；null 字段不更新） */
export async function updateWorkbenchObject(
  id: string,
  payload: WorkbenchObjectPayload,
  ontologyId: string = DEFAULT_ONTOLOGY_ID,
): Promise<WorkbenchObjectVO> {
  return apiFetchData<WorkbenchObjectVO>(objectPath(ontologyId, id), {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

/** 删除视图对象（后端逻辑删除 is_deleted=1 + status=ARCHIVED） */
export async function deleteWorkbenchObject(
  id: string,
  ontologyId: string = DEFAULT_ONTOLOGY_ID,
): Promise<void> {
  await apiFetchData(objectPath(ontologyId, id), { method: "DELETE" });
}
