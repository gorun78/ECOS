/**
 * nodeContract — 画布节点契约（P1-08）→ 2026-12-21 属性面板重构批起为 nodeSchema 的薄再导出。
 *
 * <p>历史：本文件曾是六类节点的唯一声明面（仅 entry/inbound 布尔 + defaultConfig）。
 * 重构后字段级 Schema 单源迁至 {@link ./nodeSchema}（含默认值、分组、目录源、必填校验），
 * 本文件只保留旧导出名以兼容既有引用（LogicView / nodeContract.spec），逻辑零复制。</p>
 * @license Apache-2.0
 */
import type { Node } from '@xyflow/react';
import type { LogicNodeData } from '../../../types/aiworkbench';
import { NODE_SCHEMAS, NODE_TYPES, typeLabel, type NodeType, type NodeTypeSchema } from './nodeSchema';

export { NODE_TYPES, typeLabel, type NodeType, type NodeTypeSchema };

export interface NodeContractEntry {
  entryAllowed: boolean;
  requiresInbound: boolean;
  /** 默认 config 形状（缺键由编辑器补齐）。 */
  defaultConfig: Record<string, unknown>;
}

/** 兼容旧形态：由 NODE_SCHEMAS 派生（defaultConfig 取 schema 字段缺省）。 */
export const NODE_CONTRACT: Record<NodeType, NodeContractEntry> = Object.fromEntries(
  NODE_TYPES.map((t) => [
    t,
    {
      entryAllowed: NODE_SCHEMAS[t].entryAllowed,
      requiresInbound: NODE_SCHEMAS[t].requiresInbound,
      defaultConfig: Object.fromEntries(NODE_SCHEMAS[t].fields.map((f) => [f.key, f.default])),
    },
  ]),
) as Record<NodeType, NodeContractEntry>;

export type { GraphIssue } from './nodeSchema';

/** 保存前图静态校验（实现迁至 nodeSchema，本处转调，行为与旧版兼容并增必填校验）。 */
export { validateGraph } from './nodeSchema';
