// @vitest-environment node
import { describe, it, expect } from 'vitest';
import type { Node, Edge } from '@xyflow/react';
import { NODE_TYPES, NODE_CONTRACT, validateGraph } from '../logic-canvas/nodeContract';
import type { LogicNodeData } from '../../../types/aiworkbench';

const n = (id: string, type: string, config?: Record<string, unknown>): Node<LogicNodeData> =>
  ({ id, type, position: { x: 0, y: 0 }, data: (config ? { config } : {}) as LogicNodeData });
const e = (source: string, target: string): Edge => ({ id: `${source}-${target}`, source, target });

describe('nodeContract — P1-08 画布节点契约注册表', () => {
  it('注册表与六类节点清单一致（无缺无多）', () => {
    expect(Object.keys(NODE_CONTRACT).sort()).toEqual([...NODE_TYPES].sort());
    expect(NODE_TYPES).toHaveLength(6);
  });

  it('每个类型都有默认 config 形状（编辑器可补齐）', () => {
    for (const t of NODE_TYPES) {
      expect(NODE_CONTRACT[t].defaultConfig, `${t} 缺 defaultConfig`).toBeTypeOf('object');
    }
  });

  it('合法链：trigger→llm→condition 零问题', () => {
    const issues = validateGraph(
      [n('t', 'trigger'), n('l', 'llm'), n('c', 'condition', { conditionExpr: '$.status == "ok"' })],
      [e('t', 'l'), e('l', 'c')],
    );
    expect(issues).toEqual([]);
  });

  it('未知类型 ⇒ UNKNOWN_TYPE', () => {
    const issues = validateGraph([n('t', 'trigger'), n('x', 'mystery')], [e('t', 'x')]);
    expect(issues.some(i => i.code === 'UNKNOWN_TYPE')).toBe(true);
  });

  it('非入口节点缺入边 ⇒ MISSING_INBOUND', () => {
    const issues = validateGraph([n('l', 'llm')], []);
    expect(issues.some(i => i.code === 'MISSING_INBOUND')).toBe(true);
  });

  it('悬空边 ⇒ DANGLING_EDGE', () => {
    const issues = validateGraph([n('t', 'trigger')], [e('t', 'ghost')]);
    expect(issues.some(i => i.code === 'DANGLING_EDGE')).toBe(true);
  });

  it('有环 ⇒ CYCLE', () => {
    const issues = validateGraph(
      [n('a', 'llm'), n('b', 'llm')],
      [e('a', 'b'), e('b', 'a')],
    );
    expect(issues.some(i => i.code === 'CYCLE')).toBe(true);
  });
});
