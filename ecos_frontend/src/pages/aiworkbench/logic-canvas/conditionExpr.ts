/**
 * conditionExpr — 条件表达式解析/拼接（2026-12-21 属性面板重构批）。
 *
 * <p>与后端 {@code AgentStudioService.conditionNode} 的解析正则同构：
 * {@code ^\s*(?:\$\.)?([A-Za-z0-9_.-]+)\s*(==|!=|>=|<=|>|<|contains)\s*(.+)\s*$}
 * —— 前端结构化编辑器生成的串必须能被后端解析，否则「填了不生效」。
 * 两侧任何一侧改语法，必须同批改另一侧与本文件测试。</p>
 * @license Apache-2.0
 */

export const CONDITION_OPERATORS = ['==', '!=', '>=', '<=', '>', '<', 'contains'] as const;
export type ConditionOperator = (typeof CONDITION_OPERATORS)[number];

export interface ParsedCondition {
  key: string;
  operator: ConditionOperator;
  value: string;
}

/** 与 Java 侧逐字同构的正则（Java 用 matches() 全串匹配，此处 ^...$ 等价）。 */
const CONDITION_RE = /^\s*(?:\$\.)?([A-Za-z0-9_.-]+)\s*(==|!=|>=|<=|>|<|contains)\s*(.+)\s*$/;

/** 解析条件表达式；不合法返回 null。 */
export function parseConditionExpr(expr: string | null | undefined): ParsedCondition | null {
  if (!expr) return null;
  const m = CONDITION_RE.exec(expr);
  if (!m) return null;
  return { key: m[1], operator: m[2] as ConditionOperator, value: stripQuotes(m[3].trim()) };
}

/** 按后端 stripQuotes 口径去引号（成对 " 或 ' 才剥）。 */
export function stripQuotes(value: string): string {
  if (value.length >= 2) {
    const first = value[0];
    const last = value[value.length - 1];
    if ((first === '"' && last === '"') || (first === "'" && last === "'")) {
      return value.slice(1, -1);
    }
  }
  return value;
}

/**
 * 结构化三段 → 条件表达式串。
 * 数值右值不加引号（后端 compareNumber 处理），其余加双引号；空值返回空串（UI 侧视为未填）。
 */
export function buildConditionExpr(parsed: Partial<ParsedCondition>): string {
  const key = (parsed.key ?? '').trim();
  const op = parsed.operator;
  const raw = (parsed.value ?? '').trim();
  if (!key || !op) return '';
  if (op === 'contains') {
    return `$.${key} contains ${raw}`;
  }
  const numericOps: ConditionOperator[] = ['>', '<', '>=', '<='];
  const isNumeric = /^-?\d+(\.\d+)?$/.test(raw);
  const rhs = numericOps.includes(op) || isNumeric ? raw : `"${raw}"`;
  return `$.${key} ${op} ${rhs}`;
}
