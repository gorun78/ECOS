/**
 * useOntologyWorkbenchObjects — 本体工作台四类元素（action / interface / shared_property /
 * function）的加载与 CRUD 编排。
 *
 * 承载自 `OntologyWorkbenchLayout`（H6/800 行门禁）：布局只接线，逻辑全在本 hook。
 * 两条后端链路：
 *   - action            → `/api/v1/ontology/action-types`（专用 CRUD）
 *   - interface 等三类  → `/api/v1/ecos/ontologies/{id}/objects`（通用 CRUD）
 *
 * 错误处理：失败显式回调 onError（不静默吞）；成功由调用方 toast。
 *
 * @license Apache-2.0
 */
import { useCallback } from 'react';
import {
  fetchActionTypes,
  createActionType,
  updateActionType,
  deleteActionType,
} from '../services/ontology/ontologyMappingApi';
import {
  fetchWorkbenchObjects,
  createWorkbenchObject,
  updateWorkbenchObject,
  deleteWorkbenchObject,
  fromWorkbenchInterfaceVO,
  fromWorkbenchSharedPropertyVO,
  fromWorkbenchFunctionVO,
  toInterfacePayload,
  toSharedPropertyPayload,
  toFunctionPayload,
  type WorkbenchObjectType,
} from '../services/ontology/ontologyWorkbenchObjectApi';
import { DEFAULT_ONTOLOGY_ID } from '../services/ontology/ontologyModelApi';
import type {
  ActionType,
  InterfaceType,
  SharedProperty,
  FunctionType,
} from '../types/ontology';

/** 四类可写元素类型 */
export type PersistableType = 'action' | WorkbenchObjectType;

export interface WorkbenchObjectsHooks {
  /** 重新加载四类列表（任一失败经 onError 上报，返回 null 表示该腿失败） */
  reloadActionTypes: () => Promise<ActionType[] | null>;
  reloadInterfaces: () => Promise<InterfaceType[] | null>;
  reloadSharedProperties: () => Promise<SharedProperty[] | null>;
  reloadFunctions: () => Promise<FunctionType[] | null>;
  createAction: (action: ActionType) => Promise<ActionType>;
  saveAction: (id: string, action: ActionType) => Promise<ActionType>;
  removeAction: (id: string) => Promise<void>;
  createInterface: (intf: InterfaceType) => Promise<WorkbenchObjectVOContext>;
  saveInterface: (id: string, intf: InterfaceType) => Promise<void>;
  createSharedProperty: (sp: SharedProperty) => Promise<WorkbenchObjectVOContext>;
  saveSharedProperty: (id: string, sp: SharedProperty) => Promise<void>;
  createFunction: (fn: FunctionType) => Promise<WorkbenchObjectVOContext>;
  saveFunction: (id: string, fn: FunctionType) => Promise<void>;
  removeWorkbenchObject: (type: WorkbenchObjectType, id: string) => Promise<void>;
}

/** 创建返回的最小子集（供调用方取 id 用于选中） */
export interface WorkbenchObjectVOContext {
  id: string;
}

export function useOntologyWorkbenchObjects(
  onError: (message: string) => void,
  ontologyId: string = DEFAULT_ONTOLOGY_ID,
): WorkbenchObjectsHooks {
  const reloadActionTypes = useCallback(async (): Promise<ActionType[] | null> => {
    try {
      return await fetchActionTypes();
    } catch (e: any) {
      onError(String(e?.message || e));
      return null;
    }
  }, [onError]);

  const reloadWorkbench = useCallback(
    async <T>(
      type: WorkbenchObjectType,
      mapper: (vo: import('../services/ontology/ontologyWorkbenchObjectApi').WorkbenchObjectVO) => T,
    ): Promise<T[] | null> => {
      try {
        const vos = await fetchWorkbenchObjects(type, ontologyId);
        return (vos || []).map(mapper);
      } catch (e: any) {
        onError(String(e?.message || e));
        return null;
      }
    },
    [onError, ontologyId],
  );

  const reloadInterfaces = useCallback(
    () => reloadWorkbench('interface', fromWorkbenchInterfaceVO),
    [reloadWorkbench],
  );
  const reloadSharedProperties = useCallback(
    () => reloadWorkbench('shared_property', fromWorkbenchSharedPropertyVO),
    [reloadWorkbench],
  );
  const reloadFunctions = useCallback(
    () => reloadWorkbench('function', fromWorkbenchFunctionVO),
    [reloadWorkbench],
  );

  const createAction = useCallback((action: ActionType) => createActionType(action), []);
  const saveAction = useCallback((id: string, action: ActionType) => updateActionType(id, action), []);
  const removeAction = useCallback((id: string) => deleteActionType(id), []);

  const createInterface = useCallback(
    async (intf: InterfaceType) => {
      const vo = await createWorkbenchObject(toInterfacePayload(intf), ontologyId);
      return { id: String(vo.id) };
    },
    [ontologyId],
  );
  const saveInterface = useCallback(
    async (id: string, intf: InterfaceType) => {
      await updateWorkbenchObject(id, toInterfacePayload(intf), ontologyId);
    },
    [ontologyId],
  );
  const createSharedProperty = useCallback(
    async (sp: SharedProperty) => {
      const vo = await createWorkbenchObject(toSharedPropertyPayload(sp), ontologyId);
      return { id: String(vo.id) };
    },
    [ontologyId],
  );
  const saveSharedProperty = useCallback(
    async (id: string, sp: SharedProperty) => {
      await updateWorkbenchObject(id, toSharedPropertyPayload(sp), ontologyId);
    },
    [ontologyId],
  );
  const createFunction = useCallback(
    async (fn: FunctionType) => {
      const vo = await createWorkbenchObject(toFunctionPayload(fn), ontologyId);
      return { id: String(vo.id) };
    },
    [ontologyId],
  );
  const saveFunction = useCallback(
    async (id: string, fn: FunctionType) => {
      await updateWorkbenchObject(id, toFunctionPayload(fn), ontologyId);
    },
    [ontologyId],
  );
  const removeWorkbenchObject = useCallback(
    async (type: WorkbenchObjectType, id: string) => {
      void type;
      await deleteWorkbenchObject(id, ontologyId);
    },
    [ontologyId],
  );

  return {
    reloadActionTypes,
    reloadInterfaces,
    reloadSharedProperties,
    reloadFunctions,
    createAction,
    saveAction,
    removeAction,
    createInterface,
    saveInterface,
    createSharedProperty,
    saveSharedProperty,
    createFunction,
    saveFunction,
    removeWorkbenchObject,
  };
}
