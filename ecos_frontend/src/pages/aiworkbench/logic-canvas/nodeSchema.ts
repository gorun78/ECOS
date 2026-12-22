/**
 * nodeSchema — 逻辑编排节点字段级 Schema 单源（2026-12-21 属性面板重构批）。
 *
 * <p>此前节点属性散落五处且已漂移：ConfigForm 的 168 行 switch、NodePalettePanel 内联数组、
 * graph.ts 的 DEFAULT_CONFIGS、graph.ts 的 TYPE_LABELS、LogicView 的 nodeTypes。
 * 本模块是**唯一**声明面：类型清单、分组字段、默认值、保存前静态校验全部从这里取，
 * 与后端执行器消费键逐字对齐（AgentStudioService 六类节点）。</p>
 *
 * <p>新增/改字段纪律：key 必须与后端 config 消费键逐字一致；新增键一律可选且给缺省值
 * （definition_json 向后兼容扩展，老图加载由编辑器补齐）。</p>
 * @license Apache-2.0
 */
import type { Node } from '@xyflow/react';
import type { LogicNodeData } from '../../../types/aiworkbench';

export type NodeType = 'llm' | 'tool' | 'ontology' | 'approval' | 'condition' | 'trigger';

export type FieldKind = 'text' | 'textarea' | 'number' | 'range' | 'select' | 'switch' | 'json' | 'stringList';

/** 字段分组（属性面板折叠段）。 */
export type FieldGroup = 'basic' | 'input' | 'advanced';

export type OptionsSource = 'models' | 'tools' | 'ontologyObjects' | 'ontologyDomains' | 'static';

export interface NodeFieldSchema {
  /** 对应 config 键，与后端消费键逐字一致。 */
  key: string;
  kind: FieldKind;
  group: FieldGroup;
  /** i18n 全键：aiworkbench.logic.config.{type}.{key}。 */
  labelKey: string;
  required?: boolean;
  default?: unknown;
  min?: number;
  max?: number;
  step?: number;
  /** 目录来源；static 时读 options。 */
  optionsSource?: OptionsSource;
  options?: readonly string[];
  /** 条件可见（如 trigger 的 cron 仅在 mode=cron 时显示）。 */
  visibleWhen?: (cfg: Record<string, unknown>) => boolean;
}

export interface NodeTypeSchema {
  type: NodeType;
  /** 是否允许作为起始节点（无入边）。 */
  entryAllowed: boolean;
  /** 是否必须至少一条入边。 */
  requiresInbound: boolean;
  fields: NodeFieldSchema[];
}

const isCron = (c: Record<string, unknown>) => c.triggerMode === 'cron' || c.triggerMode == null;
const isEvent = (c: Record<string, unknown>) => c.triggerMode === 'event';

export const NODE_SCHEMAS: Record<NodeType, NodeTypeSchema> = {
  trigger: {
    type: 'trigger', entryAllowed: true, requiresInbound: false,
    fields: [
      { key: 'triggerMode', kind: 'select', group: 'basic', labelKey: 'aiworkbench.logic.config.trigger.mode', default: 'manual', options: ['manual', 'cron', 'event'] },
      { key: 'cronExpr', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.trigger.cron', default: '0 0 * * *', visibleWhen: isCron },
      { key: 'timezone', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.trigger.timezone', default: 'Asia/Shanghai', visibleWhen: isCron },
      { key: 'eventKey', kind: 'text', group: 'input', labelKey: 'aiworkbench.logic.config.trigger.eventKey', default: '', visibleWhen: isEvent },
    ],
  },
  llm: {
    type: 'llm', entryAllowed: false, requiresInbound: true,
    fields: [
      { key: 'model', kind: 'select', group: 'basic', labelKey: 'aiworkbench.logic.config.llm.model', default: '', optionsSource: 'models' },
      { key: 'systemPrompt', kind: 'textarea', group: 'basic', labelKey: 'aiworkbench.logic.config.llm.systemPrompt', default: '' },
      { key: 'prompt', kind: 'textarea', group: 'input', labelKey: 'aiworkbench.logic.config.llm.prompt', default: '' },
      { key: 'inputKeys', kind: 'stringList', group: 'input', labelKey: 'aiworkbench.logic.config.llm.inputKeys', default: ['prompt', 'previousOutput'] },
      { key: 'toolName', kind: 'select', group: 'advanced', labelKey: 'aiworkbench.logic.config.llm.toolName', default: '', optionsSource: 'tools' },
      { key: 'toolChoice', kind: 'select', group: 'advanced', labelKey: 'aiworkbench.logic.config.llm.toolChoice', default: '', options: ['', 'auto', 'none', 'required'] },
      { key: 'temperature', kind: 'range', group: 'advanced', labelKey: 'aiworkbench.logic.config.llm.temperature', default: 0.7, min: 0, max: 2, step: 0.1 },
      { key: 'maxTokens', kind: 'number', group: 'advanced', labelKey: 'aiworkbench.logic.config.llm.maxTokens', default: 4096, min: 1, max: 128000 },
    ],
  },
  tool: {
    type: 'tool', entryAllowed: false, requiresInbound: true,
    fields: [
      { key: 'toolName', kind: 'select', group: 'basic', labelKey: 'aiworkbench.logic.config.tool.name', required: true, default: '', optionsSource: 'tools' },
      { key: 'toolVersion', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.tool.version', default: '1.0.0' },
      { key: 'parameters', kind: 'json', group: 'input', labelKey: 'aiworkbench.logic.config.tool.params', default: '{}' },
      { key: 'retry', kind: 'number', group: 'advanced', labelKey: 'aiworkbench.logic.config.tool.retry', default: 0, min: 0, max: 5 },
    ],
  },
  ontology: {
    type: 'ontology', entryAllowed: false, requiresInbound: true,
    fields: [
      { key: 'objectType', kind: 'select', group: 'basic', labelKey: 'aiworkbench.logic.config.ontology.objectType', default: '', optionsSource: 'ontologyObjects' },
      { key: 'queryType', kind: 'select', group: 'basic', labelKey: 'aiworkbench.logic.config.ontology.queryType', default: 'get', options: ['get', 'list', 'search', 'query'] },
      { key: 'fields', kind: 'stringList', group: 'input', labelKey: 'aiworkbench.logic.config.ontology.fields', default: [] },
      { key: 'limit', kind: 'number', group: 'advanced', labelKey: 'aiworkbench.logic.config.ontology.limit', default: 0, min: 0, max: 10000 },
    ],
  },
  approval: {
    type: 'approval', entryAllowed: false, requiresInbound: true,
    fields: [
      { key: 'approver', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.approval.approver', default: 'admin' },
      { key: 'timeout', kind: 'number', group: 'basic', labelKey: 'aiworkbench.logic.config.approval.timeout', default: 300, min: 1 },
      { key: 'approvalBlocking', kind: 'switch', group: 'basic', labelKey: 'aiworkbench.logic.config.approval.blocking', default: false },
      { key: 'domainCode', kind: 'select', group: 'advanced', labelKey: 'aiworkbench.logic.config.approval.domainCode', default: 'default', optionsSource: 'ontologyDomains' },
    ],
  },
  condition: {
    type: 'condition', entryAllowed: false, requiresInbound: true,
    fields: [
      { key: 'conditionExpr', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.condition.expr', required: true, default: '$.status == "ok"' },
      { key: 'thenBranch', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.condition.then', default: 'then' },
      { key: 'elseBranch', kind: 'text', group: 'basic', labelKey: 'aiworkbench.logic.config.condition.else', default: 'else' },
    ],
  },
};

/** 单源派生：类型清单（顺序 = 画布 palette 顺序）。 */
export const NODE_TYPES: readonly NodeType[] = Object.keys(NODE_SCHEMAS) as NodeType[];

/** 类型默认 config（缺键由编辑器用 schema default 补齐）。 */
export function defaultConfigOf(type: NodeType): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const f of NODE_SCHEMAS[type].fields) {
    out[f.key] = f.default;
  }
  return out;
}

/**
 * 旧图补齐：以 schema default 垫底、老 config 覆盖（老值优先，绝不丢用户数据）。
 * 绝不删除老 config 里的未知键（向后兼容 —— 可能来自更新版本或 legacy block）。
 */
export function mergeConfigWithDefaults(type: NodeType, config: Record<string, unknown> | undefined | null): Record<string, unknown> {
  return { ...defaultConfigOf(type), ...(config ?? {}) };
}

export const TYPE_LABELS: Record<NodeType, string> = {
  llm: 'LLM', tool: 'Tool', ontology: 'Ontology',
  approval: '审批', condition: '条件', trigger: '触发器',
};

export function typeLabel(type: NodeType): string {
  return TYPE_LABELS[type] ?? type;
}

export interface GraphIssue {
  nodeId?: string;
  code: 'UNKNOWN_TYPE' | 'ORPHAN_NODE' | 'MISSING_INBOUND' | 'DANGLING_EDGE' | 'CYCLE' | 'MISSING_FIELD';
  message: string;
}

/**
 * 保存前图静态校验：未知类型 / 孤立节点 / 缺入边 / 悬空边 / 环 / 必填字段缺失。
 * 返回空数组 = 合法。后端仍有 Kahn 环检测与 AIP-VAL-01 兜底，本层是画布侧早失败。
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
    const contract = NODE_SCHEMAS[t];
    if (!contract) {
      issues.push({ nodeId: n.id, code: 'UNKNOWN_TYPE', message: `节点 ${n.id} 类型 "${n.type}" 未在注册表` });
      continue;
    }
    const inDeg = inbound.get(n.id) ?? 0;
    if (contract.requiresInbound && inDeg === 0) {
      issues.push({ nodeId: n.id, code: 'MISSING_INBOUND', message: `节点 ${n.id}(${t}) 缺入边` });
    }
    if (!contract.entryAllowed && inDeg === 0 && nodes.length > 1) {
      const outDeg = (adj.get(n.id) ?? []).length;
      if (outDeg === 0) {
        issues.push({ nodeId: n.id, code: 'ORPHAN_NODE', message: `节点 ${n.id}(${t}) 孤立（零入零出）` });
      }
    }
    // 必填字段（与后端 AipGraphValidator required 同源：tool.toolName / condition.conditionExpr）
    const cfg = (n.data?.config ?? {}) as Record<string, unknown>;
    for (const f of contract.fields) {
      if (f.required) {
        const v = cfg[f.key];
        if (v == null || String(v).trim() === '') {
          issues.push({ nodeId: n.id, code: 'MISSING_FIELD', message: `节点 ${n.id}(${t}) 缺少必填字段 ${f.key}` });
        }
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
