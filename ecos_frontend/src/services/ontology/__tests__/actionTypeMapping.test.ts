/**
 * actionTypeMapping.test.ts — ActionType 富模型 ↔ 后端扁平模型双向映射单测
 *
 * @license Apache-2.0
 */
// @vitest-environment node
import { describe, it, expect, vi } from 'vitest';
vi.setConfig({ testTimeout: 30_000 });

import {
  fromBackendActionType,
  toBackendActionTypePayload,
} from '../ontologyMappingApi';
import type { ActionType } from '../../../types/ontology';

const richAction: ActionType = {
  id: 'act_x1',
  displayName: '审批订单',
  apiName: 'approve_order',
  description: '订单审批动作',
  parameters: [
    { id: 'p1', displayName: '订单', dataType: 'object', objectTypeId: 'ent_order', isRequired: true, description: '' },
    { id: 'p2', displayName: '备注', dataType: 'string', isRequired: false, description: '' },
  ],
  rules: [
    { id: 'r1', type: 'modify_object', targetParameterId: 'p1', propertyEdits: [{ propertyId: 'status', valueExpression: 'APPROVED' }] },
  ],
  validationRules: [
    { id: 'v1', displayName: 'status', expression: 'status eq PENDING', errorMessage: '仅待审批可操作' },
  ],
  formLayout: { sections: [{ title: '主信息', parameterIds: ['p1', 'p2'] }], buttonText: '提交' },
};

describe('toBackendActionTypePayload', () => {
  it('code 取 apiName、name 取 displayName，objectTypeId 从 object 参数推导', () => {
    const payload = toBackendActionTypePayload(richAction);
    expect(payload.name).toBe('审批订单');
    expect(payload.code).toBe('approve_order');
    expect(payload.objectTypeId).toBe('ent_order');
    expect(payload.description).toBe('订单审批动作');
  });

  it('config 是完整富模型 JSON：parameters/rules/validationRules/formLayout 全在', () => {
    const payload = toBackendActionTypePayload(richAction);
    const config = JSON.parse(String(payload.config));
    expect(config.parameters).toHaveLength(2);
    expect(config.rules).toHaveLength(1);
    expect(config.validationRules).toHaveLength(1);
    expect(config.formLayout.buttonText).toBe('提交');
    // PreconditionEngine 消费的派生键
    expect(Array.isArray(config.preconditions)).toBe(true);
    expect(Array.isArray(config.postActions)).toBe(true);
  });

  it('无 object 参数时 objectTypeId 为空串（后端强校验会拒绝，前端创建必须先选对象类型）', () => {
    const payload = toBackendActionTypePayload({ ...richAction, parameters: [] });
    expect(payload.objectTypeId).toBe('');
  });
});

describe('fromBackendActionType', () => {
  it('config 含富模型键时整体还原（config 优先）', () => {
    const payload = toBackendActionTypePayload(richAction);
    const restored = fromBackendActionType({ id: 'act_x1', ...payload });
    expect(restored.displayName).toBe('审批订单');
    expect(restored.apiName).toBe('approve_order');
    expect(restored.parameters).toHaveLength(2);
    expect(restored.parameters[0].objectTypeId).toBe('ent_order');
    expect(restored.rules).toHaveLength(1);
    expect(restored.validationRules).toHaveLength(1);
    expect(restored.formLayout?.buttonText).toBe('提交');
  });

  it('legacy 行（config 无富模型键）：回落到启发式字段映射', () => {
    const legacy = fromBackendActionType({
      id: 'act001',
      name: '用户同步',
      objectTypeId: 'ent001',
      preconditions: JSON.stringify([{ field: 'status', op: 'eq', value: 'ACTIVE' }]),
      postActions: JSON.stringify([{ field: 'synced', value: 'true' }]),
      config: JSON.stringify({ entityId: 'ent001', ruleJson: '{}' }),
    });
    expect(legacy.displayName).toBe('用户同步');
    // legacy 无 code ⇒ apiName 回落 name
    expect(legacy.apiName).toBe('用户同步');
    expect(legacy.parameters).toHaveLength(1);
    expect(legacy.parameters[0].objectTypeId).toBe('ent001');
    expect(legacy.validationRules).toHaveLength(1);
    expect(legacy.validationRules[0].expression).toContain('status');
    expect(legacy.rules).toHaveLength(1);
  });

  it('config 非法 JSON 不抛错（存量行容错）', () => {
    const restored = fromBackendActionType({ id: 'bad', name: '坏配置', config: 'not-json' });
    expect(restored.id).toBe('bad');
    expect(restored.parameters).toEqual([]);
  });

  it('往返保真：富模型 → 提交体 → 还原，关键字段逐一相等', () => {
    const payload = toBackendActionTypePayload(richAction);
    const back = fromBackendActionType({ id: richAction.id, ...payload });
    expect(back.displayName).toBe(richAction.displayName);
    expect(back.apiName).toBe(richAction.apiName);
    expect(back.description).toBe(richAction.description);
    expect(back.parameters).toEqual(richAction.parameters);
    expect(back.rules).toEqual(richAction.rules);
    expect(back.validationRules).toEqual(richAction.validationRules);
    expect(back.formLayout).toEqual(richAction.formLayout);
  });
});
