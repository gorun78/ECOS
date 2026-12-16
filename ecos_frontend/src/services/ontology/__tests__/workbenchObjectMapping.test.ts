/**
 * workbenchObjectMapping.test.ts — interface / shared_property / function
 * 三类视图对象 VO ↔ 前端类型映射单测（code↔apiName、name↔displayName、definition 差异字段）
 *
 * @license Apache-2.0
 */
// @vitest-environment node
import { describe, it, expect, vi } from 'vitest';
vi.setConfig({ testTimeout: 30_000 });

import {
  fromWorkbenchInterfaceVO,
  toInterfacePayload,
  fromWorkbenchSharedPropertyVO,
  toSharedPropertyPayload,
  fromWorkbenchFunctionVO,
  toFunctionPayload,
  type WorkbenchObjectVO,
} from '../ontologyWorkbenchObjectApi';
import type { InterfaceType, SharedProperty, FunctionType } from '../../../types/ontology';

const baseVO = { ontologyId: 'ont001', status: 'ACTIVE' };

describe('interface 映射', () => {
  const intf: InterfaceType = {
    id: 'intf_1',
    displayName: '可联系',
    apiName: 'contactable',
    description: '具备联系方式的对象',
    properties: [
      { id: 'ip1', displayName: '联系人', apiName: 'contact_name', dataType: 'string', isRequired: true, description: '' },
    ],
  };

  it('提交体：code=apiName、name=displayName、definition 承载 properties', () => {
    const payload = toInterfacePayload(intf);
    expect(payload.objectType).toBe('interface');
    expect(payload.code).toBe('contactable');
    expect(payload.name).toBe('可联系');
    expect((payload.definition?.properties as unknown[]).length).toBe(1);
  });

  it('VO → 前端类型：code/name 正确映射，properties 从 definition 还原', () => {
    const vo: WorkbenchObjectVO = {
      ...baseVO, id: 'wb1', objectType: 'interface', code: 'contactable', name: '可联系',
      description: '具备联系方式的对象', definition: { properties: intf.properties },
    };
    const restored = fromWorkbenchInterfaceVO(vo);
    expect(restored.id).toBe('wb1');
    expect(restored.apiName).toBe('contactable');
    expect(restored.displayName).toBe('可联系');
    expect(restored.properties).toEqual(intf.properties);
  });

  it('definition 缺失时 properties 为空数组（不抛错）', () => {
    const restored = fromWorkbenchInterfaceVO({ ...baseVO, id: 'wb2', objectType: 'interface', code: 'c', name: 'n' });
    expect(restored.properties).toEqual([]);
  });
});

describe('shared_property 映射', () => {
  const sp: SharedProperty = {
    id: 'sp_1',
    displayName: '业务状态',
    apiName: 'status',
    dataType: 'string',
    description: '统一生命周期状态',
  };

  it('提交体：definition 承载 dataType', () => {
    const payload = toSharedPropertyPayload(sp);
    expect(payload.objectType).toBe('shared_property');
    expect(payload.code).toBe('status');
    expect(payload.definition?.dataType).toBe('string');
  });

  it('VO → 前端类型：dataType 从 definition 还原', () => {
    const restored = fromWorkbenchSharedPropertyVO({
      ...baseVO, id: 'wb3', objectType: 'shared_property', code: 'status', name: '业务状态',
      definition: { dataType: 'integer' },
    });
    expect(restored.dataType).toBe('integer');
    expect(restored.apiName).toBe('status');
  });

  it('definition 缺 dataType 时回落 string', () => {
    const restored = fromWorkbenchSharedPropertyVO({
      ...baseVO, id: 'wb4', objectType: 'shared_property', code: 'c', name: 'n',
    });
    expect(restored.dataType).toBe('string');
  });
});

describe('function 映射', () => {
  const fn: FunctionType = {
    id: 'fn_1',
    displayName: '员工司龄',
    apiName: 'calc_tenure',
    description: '按入职日期计算司龄',
    returnType: 'integer',
    returnObjectTypeId: undefined,
    parameters: [{ name: 'empNo', dataType: 'string', description: '工号', isRequired: true }],
    code: 'SELECT 1',
    associatedObjectType: 'Employee',
  };

  it('提交体：源码落 definition.code（不与 VO.code/apiName 混淆）', () => {
    const payload = toFunctionPayload(fn);
    expect(payload.objectType).toBe('function');
    expect(payload.code).toBe('calc_tenure');
    expect(payload.definition?.code).toBe('SELECT 1');
    expect(payload.definition?.returnType).toBe('integer');
    expect(payload.definition?.associatedObjectType).toBe('Employee');
  });

  it('VO → 前端类型：definition.code 还原为函数源码', () => {
    const restored = fromWorkbenchFunctionVO({
      ...baseVO, id: 'wb5', objectType: 'function', code: 'calc_tenure', name: '员工司龄',
      description: '按入职日期计算司龄',
      definition: { returnType: 'integer', parameters: fn.parameters, code: 'SELECT 1', associatedObjectType: 'Employee' },
    });
    expect(restored.apiName).toBe('calc_tenure');
    expect(restored.code).toBe('SELECT 1');
    expect(restored.parameters).toHaveLength(1);
    expect(restored.associatedObjectType).toBe('Employee');
  });

  it('definition 为空时安全兜底（returnType=string、code 空串）', () => {
    const restored = fromWorkbenchFunctionVO({ ...baseVO, id: 'wb6', objectType: 'function', code: 'c', name: 'n' });
    expect(restored.returnType).toBe('string');
    expect(restored.code).toBe('');
    expect(restored.parameters).toEqual([]);
  });

  it('三类往返：提交体定义字段与还原结果逐项一致', () => {
    const back = fromWorkbenchFunctionVO({
      ...baseVO, id: 'wb7', objectType: 'function',
      ...toFunctionPayload(fn),
    } as unknown as WorkbenchObjectVO);
    expect(back.returnType).toBe(fn.returnType);
    expect(back.code).toBe(fn.code);
    expect(back.parameters).toEqual(fn.parameters);
    expect(back.associatedObjectType).toBe(fn.associatedObjectType);
  });
});
