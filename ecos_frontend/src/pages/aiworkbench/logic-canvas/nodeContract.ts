/**
 * nodeContract — 画布节点类型单一注册表（P1-08，2026-12-04）。
 *
 * <p>前后端六类节点（llm/tool/ontology/approval/condition/trigger）此前只在
 * LogicView 的 `nodeTypes` 与后端 AgentStudioService 各自枚举——新增/改类型时两处
 * 易漂移。本模块是前端**唯一**声明面：类型清单、默认配置、保存前静态校验都从这里取；
 * 任何新类型必须在此登记（`NODE_CONTRACT` 只增），否则 `validateGraph` 直接判非法。</p>
 * @license Apache-2.0
 */
import type { Node } from '@xyflow/react';
import type { LogicNodeData } from '../../../types/aiworkbench';

export const NODE_TYPES = ['llm', 'tool', 'ontology', 'approval', 'condition', 'trigger'] as const;
export type NodeType = (typeof NODE_TYPES)[number];

export interface NodeContractEntry {
  /** 是否允许作为起始节点（无入边）。 */
  entryAllowed: boolean;
  /** 是否必须至少一条入边（非触发类）。 */
  requiresInbound: boolean;
  /** 默认 config 形状（缺键由编辑器补齐）。 */
  defaultConfig: Record<string, unknown>;
}

export const NODE_CONTRACT: Record<NodeType, NodeContractEntry> = {
  trigger: { entryAllowed: true, requiresInbound: false, defaultConfig: { cronExpr: '', timezone: 'Asia/Shanghai' } },
  llm: { entryAllowed: false, requiresInbound: true, defaultConfig: { systemPrompt: '', inputKeys: ['prompt', 'previousOutput'] } },
  tool: { entryAllowed: false, requiresInbound: true, defaultConfig: { toolName: '', toolVersion: '1.0.0', parameters: '{}' } },
  ontology: { entryAllowed: false, requiresInbound: true, defaultConfig: { ontologyQuery: '' } },
  approval: { entryAllowed: false, requiresInbound: true, defaultConfig: { approver: 'admin', timeout: 300 } },
  condition: { entryAllowed: false, requiresInbound: true, defaultConfig: { conditionExpr: '$.status == "ok"' } },
};

export interface GraphIssue {
  nodeId?: string;
  code: 'UNKNOWN_TYPE' | 'ORPHAN_NODE' | 'MISSING_INBOUND' | 'DANGLING_EDGE' | 'CYCLE';
  message: string;
}

/**
 * 保存前图静态校验：未知类型 / 孤立节点 / 缺入边 / 悬空边 / 环。
 * 返回空数组 = 合法。后端仍有 Kahn 环检测兜底，本层是画布侧早失败。
 */
export function validateGraph(
  nodes: Node<LogicNodeData>[],
  edges: ReadonlyArray<{ source: string; target: string }>,
): GraphIssue[] {
  const issues: GraphIssue[] = [];
  const ids = new Set(nodes.map(n => n.id));
  const inbound = new Map<string, number>();
  const adj = new Map<string, string[]>();
  nodes.forEach(n => { inbound.set(n.id, 0); adj.set(n.id, []); });

  for (const e of edges) {
    if (!ids.has(e.source) || !ids.has(e.target)) {
      issues.push({ code: 'DANGLING_EDGE', message: `边 ${e.source}→${e.target} 指向不存在节点` });
      continue;
    }
    inbound.set(e.target, (inbound.get(e.target) ?? 0) + 1);
    adj.get(e.source)!.push(e.target);
  }

  for (const n of nodes) {
    const t = n.type as NodeType;
    const contract = NODE_CONTRACT[t];
    if (!contract) {
      issues.push({ nodeId: n.id, code: 'UNKNOWN_TYPE', message: `节点 ${n.id} 类型 "${n.type}" 未在注册表` });
      continue;
    }
    const inDeg = inbound.get(n.id) ?? 0;
    if (contract.requiresInbound && inDeg === 0) {
      issues.push({ nodeId: n.id, code: 'MISSING_INBOUND', message: `节点 ${n.id}(${t}) 缺入边` });
    }
    if (!contract.entryAllowed && inDeg === 0 && nodes.length > 1) {
      // 非入口节点却无入边，若同时无出边则完全孤立
      const outDeg = (adj.get(n.id) ?? []).length;
      if (outDeg === 0) {
        issues.push({ nodeId: n.id, code: 'ORPHAN_NODE', message: `节点 ${n.id}(${t}) 孤立（零入零出）` });
      }
    }
  }

  // 环检测（Kahn）
  const indeg = new Map(inbound);
  const queue = nodes.filter(n => (indeg.get(n.id) ?? 0) === 0).map(n => n.id);
  let visited = 0;
  while (queue.length > 0) {
    const cur = queue.shift()!;
    visited++;
    for (const next of adj.get(cur) ?? []) {
      indeg.set(next, (indeg.get(next) ?? 1) - 1);
      if ((indeg.get(next) ?? 0) === 0) queue.push(next);
    }
  }
  if (visited !== nodes.length) {
    issues.push({ code: 'CYCLE', message: '图中存在环（Kahn 未遍历完）' });
  }

  return issues;
}
