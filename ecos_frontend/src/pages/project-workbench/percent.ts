/**
 * 场景工作台指标格式化（F-04 整改，2026-12-04）。
 *
 * <p><b>契约</b>：后端 {@code safety_index_target}/{@code actual_safety_index}
 * 及比例类指标一律为 <b>0~1 小数</b>（DDL V123/V193 {@code NUMERIC(8,4)}，seed 0.9500）。
 * 展示层必须乘以 100 再加 %；禁止把 0.999 直接拼成 "1.00%"（历史缺陷 F-04：
 * 原 {@code fmtIndex} 直接 toFixed 导致 0.95 显示为 0.95%）。</p>
 *
 * <p>同一函数供所有百分比 KPI 消费（禁止页面各自重复实现）。</p>
 */

/** 缺失/非法占位（不产生虚假数值）。 */
export const PERCENT_PLACEHOLDER = '—';

/**
 * 0~1 比例（或已是 0~100 的数值 → 按 >1 视为百分数直通）→ 展示字符串。
 *
 * 规则：
 * - null/undefined/空串 → {@link PERCENT_PLACEHOLDER}
 * - 非数字 → 原样返回（不伪造）
 * - 0~1（含 1）→ ×100 保留两位 + %
 * - >1 且 ≤100 → 视为已是百分数，保留两位 + %（兼容 0~100 历史数据）
 * - 越界（<0 或 >100）→ 原样返回，标记非法
 */
export function formatPercent(v: number | string | null | undefined): string {
  if (v === null || v === undefined || v === '') return PERCENT_PLACEHOLDER;
  const n = typeof v === 'string' ? parseFloat(v) : v;
  if (Number.isNaN(n)) return String(v);
  if (n < 0 || n > 100) return String(v);
  const pct = n <= 1 ? n * 100 : n;
  return `${pct.toFixed(2)}%`;
}

/**
 * 向导输入百分比字符串（如 "99.90%"）→ 0~1 数值。
 * 契约：数据库与 API 一律 0~1，输入含 % 除以 100，无 % 的数字按「百分数」语义也除以 100
 * （避免用户输入 99.9 存成 99.9 的越界值）。非法/越界返回 null。
 */
export function parsePercentInput(v: string): number | null {
  const raw = String(v).replace('%', '').trim();
  if (!raw) return null;
  const n = parseFloat(raw);
  if (Number.isNaN(n)) return null;
  // 输入语义统一为「百分数」：99.9 / 99.9% → 0.999；0.5 → 0.005？——不，向导输入约定为百分数，
  // 故 0.5 表示 0.5%（=0.005）。为避免歧义，调用方仅在向导字段使用百分数输入。
  if (n < 0 || n > 100) return null;
  return n / 100;
}
