// @vitest-environment node
/**
 * nodeSchema 单源测试（2026-12-21 属性面板重构批）。
 * 守护：六类型字段非空、必填与后端 AipGraphValidator 对齐、默认值落在 min/max/枚举内、
 * mergeConfigWithDefaults 老值优先且不丢未知键、validateGraph 必填缺失早失败。
 * @license Apache-2.0
 */
import { describe, expect, it } from 'vitest';
import type { Node } from '@xyflow/react';
import type { LogicNodeData } from '../../../types/aiworkbench';
import {
  NODE_SCHEMAS,
  NODE_TYPES,
  defaultConfigOf,
  mergeConfigWithDefaults,
  validateGraph,
  type NodeFieldSchema,
} from '../logic-canvas/nodeSchema';

function nodeOf(id: string, type: string, config: Record<string, unknown> = {}): Node<LogicNodeData> {
  return {
    id,
    type,
    position: { x: 0, y: 0 },
    data: { type: type as LogicNodeData['type'], label: type, status: 'idle', config: config as never },
  };
}

describe('NODE_SCHEMAS', () => {
  it('六类节点全部登记且字段非空', () => {
    expect(NODE_TYPES).toEqual(['trigger', 'llm', 'tool', 'ontology', 'approval', 'condition']);
    for (const t of NODE_TYPES) {
      expect(NODE_SCHEMAS[t].fields.length).toBeGreaterThan(0);
    }
  });

  it('必填字段与后端 AipGraphValidator requiredFieldsOf 同源', () => {
    const required = NODE_TYPES.flatMap((t) =>
      NODE_SCHEMAS[t].fields.filter((f) => f.required).map((f) => `${t}.${f.key}`),
    );
    expect(required.sort()).toEqual(['condition.conditionExpr', 'tool.toolName']);
  });

  it('每个字段 labelKey 以 aiworkbench.logic.config. 开头', () => {
    for (const t of NODE_TYPES) {
      for (const f of NODE_SCHEMAS[t].fields) {
        expect(f.labelKey.startsWith('aiworkbench.logic.config.')).toBe(true);
      }
    }
  });

  it('默认值落在 min/max 与静态枚举内', () => {
    for (const t of NODE_TYPES) {
      for (const f of NODE_SCHEMAS[t].fields) {
        const v = f.default;
        if (typeof v === 'number') {
          if (f.min != null) expect(v).toBeGreaterThanOrEqual(f.min);
          if (f.max != null) expect(v).toBeLessThanOrEqual(f.max);
        }
        if (f.optionsSource === 'static' && f.options && typeof v === 'string') {
          expect(f.options).toContain(v);
        }
      }
    }
  });

  it('字段 key 在类型内唯一', () => {
    for (const t of NODE_TYPES) {
      const keys = NODE_SCHEMAS[t].fields.map((f: NodeFieldSchema) => f.key);
      expect(new Set(keys).size).toBe(keys.length);
    }
  });
});

describe('defaultConfigOf / mergeConfigWithDefaults', () => {
  it('默认 config 覆盖全部字段键', () => {
    for (const t of NODE_TYPES) {
      const cfg = defaultConfigOf(t);
      for (const f of NODE_SCHEMAS[t].fields) {
        expect(cfg).toHaveProperty(f.key);
      }
    }
  });

  it('老值优先、新键补齐、未知键保留', () => {
    const merged = mergeConfigWithDefaults('llm', {
      prompt: '老提示词',
      legacyExtra: '保留我',
    });
    expect(merged.prompt).toBe('老提示词');
    expect(merged.temperature).toBe(0.7);
    expect(merged.legacyExtra).toBe('保留我');
  });

  it('空 config 等价于默认 config', () => {
    expect(mergeConfigWithDefaults('tool', null)).toEqual(defaultConfigOf('tool'));
    expect(mergeConfigWithDefaults('tool', undefined)).toEqual(defaultConfigOf('tool'));
  });
});

describe('validateGraph 必填字段', () => {
  it('tool 缺 toolName 报 MISSING_FIELD', () => {
    const nodes = [nodeOf('trigger-1', 'trigger'), nodeOf('tool-1', 'tool', { toolName: '' })];
    const issues = validateGraph(nodes, [{ source: 'trigger-1', target: 'tool-1' }]);
    expect(issues.some((i) => i.code === 'MISSING_FIELD' && i.nodeId === 'tool-1')).toBe(true);
  });

  it('condition 缺 conditionExpr 报 MISSING_FIELD', () => {
    const nodes = [nodeOf('trigger-1', 'trigger'), nodeOf('condition-1', 'condition', {})];
    const issues = validateGraph(nodes, [{ source: 'trigger-1', target: 'condition-1' }]);
    expect(issues.some((i) => i.code === 'MISSING_FIELD' && i.nodeId === 'condition-1')).toBe(true);
  });

  it('必填齐全的链式图合法', () => {
    const nodes = [
      nodeOf('trigger-1', 'trigger'),
      nodeOf('tool-1', 'tool', { toolName: 'graph_query' }),
      nodeOf('condition-1', 'condition', { conditionExpr: '$.status == "ok"' }),
    ];
    const issues = validateGraph(nodes, [
      { source: 'trigger-1', target: 'tool-1' },
      { source: 'tool-1', target: 'condition-1' },
    ]);
    expect(issues).toEqual([]);
  });
});
