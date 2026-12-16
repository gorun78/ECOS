/**
 * useOntologyElementActions — 本体工作台「新建 / 删除」元素动作编排。
 *
 * 自 `OntologyWorkbenchLayout` 抽出（§十 ≤800 行门禁）：布局只接线，动作实现全部在此。
 * 覆盖六类：object/link（既有）与 action/interface/shared_property/function（2026-12-16 上线）。
 * 文案经调用方注入的 `messages`（hook 内不碰 i18n），toast 亦由调用方回调承接。
 *
 * @license Apache-2.0
 */
import { useCallback } from 'react';
import {
  createEntity,
  deleteEntity,
  createRelationship,
  deleteRelationship,
  fetchRelationships,
  mapRelationshipToLinkType,
} from '../services/ontologyApi';
import { DEFAULT_ONTOLOGY_ID } from '../services/ontology/ontologyModelApi';
import type {
  ObjectType,
  LinkType,
  ActionType,
  InterfaceType,
  SharedProperty,
  FunctionType,
} from '../types/ontology';
import type { useOntologyWorkbenchObjects } from './useOntologyWorkbenchObjects';

export type CreatableType = 'object' | 'link' | 'action' | 'interface' | 'shared_property' | 'function';
export type PendingDeleteCategory = CreatableType;

/** 调用方注入的文案（已翻译、已替换占位符），保持 hook 与 i18n 解耦 */
export interface ElementActionMessages {
  objectDefaultName: string;
  objectDefaultDescription: string;
  objectCreated: string;
  linkDefaultName: string;
  linkCreated: string;
  actionDefaultName: string;
  interfaceDefaultName: string;
  sharedPropertyDefaultName: string;
  functionDefaultName: string;
  elementCreated: string;
  elementDeleted: string;
  createFailed: string;
  linkCreateFailed: string;
  deleteFailed: string;
  dataLoadFailed: string;
  needTwoObjectTypes: string;
}

export interface ElementActionContext {
  objectTypes: ObjectType[];
  linkTypes: LinkType[];
  serverObjectTypes: ObjectType[];
  actionTypes: ActionType[];
  interfaces: InterfaceType[];
  sharedProperties: SharedProperty[];
  functionTypes: FunctionType[];
  /** 选中新创建元素（创建成功后调用） */
  onCreated: (type: CreatableType, id: string) => void;
  onObjectReload: () => Promise<void>;
  onLinksChanged: (links: LinkType[]) => void;
  onObjectsChanged: (objects: ObjectType[]) => void;
  onServerObjectsChanged: (objects: ObjectType[]) => void;
  onLinksRemoved: (ids: string[]) => void;
  onActionTypesChanged: (list: ActionType[]) => void;
  onInterfacesChanged: (list: InterfaceType[]) => void;
  onSharedPropertiesChanged: (list: SharedProperty[]) => void;
  onFunctionTypesChanged: (list: FunctionType[]) => void;
  toast: (type: 'success' | 'info' | 'error', message: string) => void;
}

type Persist = ReturnType<typeof useOntologyWorkbenchObjects>;

export function useOntologyElementActions(persist: Persist, messages: ElementActionMessages) {
  const create = useCallback(async (type: CreatableType, ctx: ElementActionContext) => {
    const defaultNum = Date.now().toString().slice(-4);
    const replaceN = (s: string) => s.replace('{n}', defaultNum);
    const replaceError = (s: string, err: unknown) => s.replace('{error}', String((err as Error)?.message ?? err));

    if (type === 'object') {
      try {
        const created = await createEntity({
          name: replaceN(messages.objectDefaultName),
          code: `custom_obj_${defaultNum}`,
          description: messages.objectDefaultDescription,
          entityType: 'MASTER',
        });
        ctx.toast('success', messages.objectCreated.replace('{name}', created.name));
        await ctx.onObjectReload();
      } catch (e) {
        ctx.toast('error', replaceError(messages.createFailed, e));
      }
      return;
    }

    if (type === 'link') {
      if (ctx.objectTypes.length < 2) {
        ctx.toast('error', messages.needTwoObjectTypes);
        return;
      }
      try {
        await createRelationship({
          sourceEntityId: ctx.objectTypes[0].id,
          targetEntityId: ctx.objectTypes[1].id,
          name: replaceN(messages.linkDefaultName),
          code: `custom_link_${defaultNum}`,
          relationshipType: 'ONE_TO_MANY',
        });
        ctx.toast('success', messages.linkCreated);
        try {
          const rels = await fetchRelationships();
          ctx.onLinksChanged((rels || []).map(mapRelationshipToLinkType));
        } catch (reloadErr) {
          ctx.toast('error', replaceError(messages.dataLoadFailed, reloadErr));
        }
      } catch (e) {
        ctx.toast('error', replaceError(messages.linkCreateFailed, e));
      }
      return;
    }

    if (type === 'action') {
      const objectTypeId = ctx.serverObjectTypes[0]?.id;
      if (!objectTypeId) {
        ctx.toast('error', messages.needTwoObjectTypes);
        return;
      }
      try {
        const created = await persist.createAction({
          id: '',
          displayName: replaceN(messages.actionDefaultName),
          apiName: `custom_action_${defaultNum}`,
          description: '',
          parameters: [
            {
              id: `custom_action_${defaultNum}_target`,
              displayName: '目标对象',
              dataType: 'object',
              objectTypeId,
              isRequired: true,
              description: '',
            },
          ],
          rules: [],
          validationRules: [],
        });
        ctx.toast('success', messages.elementCreated.replace('{name}', created.displayName));
        const acts = await persist.reloadActionTypes();
        if (acts) ctx.onActionTypesChanged(acts);
        ctx.onCreated('action', created.id);
      } catch (e) {
        ctx.toast('error', replaceError(messages.createFailed, e));
      }
      return;
    }

    try {
      let createdId = '';
      if (type === 'interface') {
        const r = await persist.createInterface({
          id: '',
          displayName: replaceN(messages.interfaceDefaultName),
          apiName: `custom_interface_${defaultNum}`,
          description: '',
          properties: [],
        });
        createdId = r.id;
        const list = await persist.reloadInterfaces();
        if (list) ctx.onInterfacesChanged(list);
      } else if (type === 'shared_property') {
        const r = await persist.createSharedProperty({
          id: '',
          displayName: replaceN(messages.sharedPropertyDefaultName),
          apiName: `custom_shared_${defaultNum}`,
          dataType: 'string',
          description: '',
        });
        createdId = r.id;
        const list = await persist.reloadSharedProperties();
        if (list) ctx.onSharedPropertiesChanged(list);
      } else {
        const r = await persist.createFunction({
          id: '',
          displayName: replaceN(messages.functionDefaultName),
          apiName: `custom_function_${defaultNum}`,
          description: '',
          returnType: 'string',
          parameters: [],
          code: '',
        });
        createdId = r.id;
        const list = await persist.reloadFunctions();
        if (list) ctx.onFunctionTypesChanged(list);
      }
      ctx.toast('success', messages.elementCreated.replace('{name}', createdId));
      ctx.onCreated(type, createdId);
    } catch (e) {
      ctx.toast('error', replaceError(messages.createFailed, e));
    }
  }, [persist, messages]);

  const remove = useCallback(async (
    category: PendingDeleteCategory,
    id: string,
    ctx: ElementActionContext,
  ) => {
    const replaceError = (err: unknown) => messages.deleteFailed.replace('{error}', String((err as Error)?.message ?? err));
    try {
      if (category === 'object') {
        await deleteEntity(id, DEFAULT_ONTOLOGY_ID);
        ctx.onObjectsChanged(ctx.objectTypes.filter(ot => ot.id !== id));
        ctx.onServerObjectsChanged(ctx.serverObjectTypes.filter(ot => ot.id !== id));
        ctx.onLinksChanged(
          ctx.linkTypes.filter(lt => lt.sourceObjectType !== id && lt.targetObjectType !== id),
        );
        ctx.toast('success', messages.elementDeleted);
      } else if (category === 'link') {
        await deleteRelationship(id);
        ctx.onLinksRemoved([id]);
        ctx.toast('success', messages.elementDeleted);
      } else if (category === 'action') {
        await persist.removeAction(id);
        ctx.onActionTypesChanged(ctx.actionTypes.filter(a => a.id !== id));
        ctx.toast('success', messages.elementDeleted);
      } else if (category === 'interface') {
        await persist.removeWorkbenchObject('interface', id);
        ctx.onInterfacesChanged(ctx.interfaces.filter(i => i.id !== id));
        ctx.toast('success', messages.elementDeleted);
      } else if (category === 'shared_property') {
        await persist.removeWorkbenchObject('shared_property', id);
        ctx.onSharedPropertiesChanged(ctx.sharedProperties.filter(s => s.id !== id));
        ctx.toast('success', messages.elementDeleted);
      } else {
        await persist.removeWorkbenchObject('function', id);
        ctx.onFunctionTypesChanged(ctx.functionTypes.filter(f => f.id !== id));
        ctx.toast('success', messages.elementDeleted);
      }
    } catch (e) {
      ctx.toast('error', replaceError(e));
    }
  }, [persist, messages]);

  return { create, remove };
}
