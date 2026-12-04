/**
 * OW-005 行为测试 —— 属性类型枚举双向映射。
 *
 * 修复前实测缺陷：NUMBER / DATETIME / JSON 三种后端枚举被静默降级为 'string'，
 * 编辑器回显时类型丢失；写侧又把前端小写值直接上传后端。
 *
 * 环境注记：纯函数测试用 node 环境（vite.config test 注释已登记本机 jsdom 链
 * html-encoding-sniffer→@exodus/bytes ERR_REQUIRE_ESM 缺陷，与业务代码无关）。
 *
 * @vitest-environment node
 */
import { describe, it, expect } from 'vitest';
import {
  normalizePropertyDataType,
  toBackendPropertyType,
  mapPropertyToPropertyType,
  mapRelationshipToLinkType,
} from '../ontologyModelApi';

describe('OW-005 normalizePropertyDataType（读侧：后端大写 → 前端小写）', () => {
  it('全部 5 个编辑器枚举不丢失', () => {
    expect(normalizePropertyDataType('STRING')).toBe('string');
    expect(normalizePropertyDataType('NUMBER')).toBe('decimal');
    expect(normalizePropertyDataType('BOOLEAN')).toBe('boolean');
    expect(normalizePropertyDataType('DATETIME')).toBe('timestamp');
    expect(normalizePropertyDataType('JSON')).toBe('json');
  });

  it('后端 7 值原生枚举直通', () => {
    for (const v of ['string', 'integer', 'decimal', 'boolean', 'date', 'timestamp', 'geopoint', 'json']) {
      expect(normalizePropertyDataType(v)).toBe(v);
    }
    expect(normalizePropertyDataType('INTEGER')).toBe('integer');
    expect(normalizePropertyDataType('GEOPOINT')).toBe('geopoint');
  });

  it('旧别名与未知值：别名映射、未知显式回落 string', () => {
    expect(normalizePropertyDataType('INT')).toBe('integer');
    expect(normalizePropertyDataType('DOUBLE')).toBe('decimal');
    expect(normalizePropertyDataType('BOOL')).toBe('boolean');
    expect(normalizePropertyDataType('OBJECT')).toBe('json');
    expect(normalizePropertyDataType('WHATEVER')).toBe('string');
    expect(normalizePropertyDataType(undefined)).toBe('string');
    expect(normalizePropertyDataType('')).toBe('string');
  });
});

describe('OW-005 toBackendPropertyType（写侧：前端小写 → 后端大写）', () => {
  it('往返一致（round-trip）', () => {
    for (const v of ['string', 'integer', 'decimal', 'boolean', 'date', 'timestamp', 'geopoint', 'json']) {
      expect(normalizePropertyDataType(toBackendPropertyType(v))).toBe(v);
    }
  });

  it('编辑器 5 值上传大写', () => {
    expect(toBackendPropertyType('string')).toBe('STRING');
    expect(toBackendPropertyType('decimal')).toBe('DECIMAL');
    expect(toBackendPropertyType('boolean')).toBe('BOOLEAN');
    expect(toBackendPropertyType('timestamp')).toBe('TIMESTAMP');
    expect(toBackendPropertyType('json')).toBe('JSON');
  });
});

describe('mapPropertyToPropertyType（OW-003：主键与唯一性语义分离）', () => {
  const base = {
    id: 'p1', entityId: 'e1', code: 'c', name: 'n', propertyType: 'STRING',
    requiredFlag: 0, searchableFlag: 0,
  };
  it('uniqueFlag=1 → isUnique=true 但 isPrimaryKey=false（唯一性禁转主键）', () => {
    const p = mapPropertyToPropertyType({ ...base, uniqueFlag: 1, primaryKeyFlag: 0 } as any);
    expect(p.isUnique).toBe(true);
    expect(p.isPrimaryKey).toBe(false);
    expect(p.dataType).toBe('string');
  });
  it('primaryKeyFlag=1 → isPrimaryKey=true 但 isUnique=false（二者正交）', () => {
    const p = mapPropertyToPropertyType({ ...base, uniqueFlag: 0, primaryKeyFlag: 1 } as any);
    expect(p.isPrimaryKey).toBe(true);
    expect(p.isUnique).toBe(false);
  });
  it('二者可同时为 1（主键隐含唯一）', () => {
    const p = mapPropertyToPropertyType({ ...base, uniqueFlag: 1, primaryKeyFlag: 1 } as any);
    expect(p.isPrimaryKey).toBe(true);
    expect(p.isUnique).toBe(true);
  });
  it('description 真实透传（此前恒空串）', () => {
    const p = mapPropertyToPropertyType({ ...base, description: '客户等级' } as any);
    expect(p.description).toBe('客户等级');
  });
});

describe('mapRelationshipToLinkType（OW-004：四种基数 + 映射键透传）', () => {
  const rel = (t: string, extra: Record<string, unknown> = {}) => ({
    id: 'r1', sourceEntityId: 'e1', targetEntityId: 'e2',
    code: 'owns', name: '拥有', relationshipType: t, ...extra,
  });
  it('四种基本关系类型各自映射到不同基数（不再折叠为 1:N）', () => {
    expect(mapRelationshipToLinkType(rel('ONE_TO_ONE') as any).cardinality).toBe('1:1');
    expect(mapRelationshipToLinkType(rel('ONE_TO_MANY') as any).cardinality).toBe('1:N');
    expect(mapRelationshipToLinkType(rel('MANY_TO_ONE') as any).cardinality).toBe('N:1');
    expect(mapRelationshipToLinkType(rel('MANY_TO_MANY') as any).cardinality).toBe('M:N');
  });
  it('描述与 sourceKey/targetKey 真实透传（此前恒空）', () => {
    const l = mapRelationshipToLinkType(rel('ONE_TO_MANY', {
      description: '订单归属客户', sourceKey: 'customer_id', targetKey: 'id',
    }) as any);
    expect(l.description).toBe('订单归属客户');
    expect(l.mapping.foreignKeyMapping.sourceKey).toBe('customer_id');
    expect(l.mapping.foreignKeyMapping.targetKey).toBe('id');
  });
  it('未知类型回落 1:N 仅作展示兜底（写侧由服务端 ONT-030 显式拒绝）', () => {
    expect(mapRelationshipToLinkType(rel('WEIRD') as any).cardinality).toBe('1:N');
  });
});
