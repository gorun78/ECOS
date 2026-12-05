/**
 * F-04 百分比契约单测（2026-12-04）。
 * 契约：后端 0~1（DDL NUMERIC(8,4)，seed 0.9500）→ 展示 ×100。
 * 钉死任务书要求：0.999 → 99.90%、0 → 0.00%、1 → 100.00%、非法不显示成有效数值。
 */
import { describe, expect, it } from 'vitest';
import { formatPercent, parsePercentInput, PERCENT_PLACEHOLDER } from '../percent';

describe('formatPercent（0~1 → 展示百分比）', () => {
  it('0.999 → 99.90%（历史缺陷：曾显示 1.00%）', () => {
    expect(formatPercent(0.999)).toBe('99.90%');
  });
  it('0 → 0.00%', () => {
    expect(formatPercent(0)).toBe('0.00%');
  });
  it('1 → 100.00%', () => {
    expect(formatPercent(1)).toBe('100.00%');
  });
  it('0.95（seed sc001 target）→ 95.00%', () => {
    expect(formatPercent(0.95)).toBe('95.00%');
  });
  it('字符串数值 "0.87" → 87.00%', () => {
    expect(formatPercent('0.87')).toBe('87.00%');
  });
  it('0~100 历史百分数 87.5 → 87.50%（直通）', () => {
    expect(formatPercent(87.5)).toBe('87.50%');
  });
  it('null/undefined/空串 → 占位 —', () => {
    expect(formatPercent(null)).toBe(PERCENT_PLACEHOLDER);
    expect(formatPercent(undefined)).toBe(PERCENT_PLACEHOLDER);
    expect(formatPercent('')).toBe(PERCENT_PLACEHOLDER);
  });
  it('非法输入不显示成有效数值（原样返回，不伪造 %）', () => {
    expect(formatPercent('abc')).toBe('abc');
    expect(formatPercent(Number.NaN)).toBe('NaN');
  });
  it('越界值不伪造百分比', () => {
    expect(formatPercent(150)).toBe('150');
    expect(formatPercent(-0.1)).toBe('-0.1');
  });
});

describe('parsePercentInput（输入百分数 → 0~1）', () => {
  it('"99.90%" → 0.999', () => {
    expect(parsePercentInput('99.90%')).toBeCloseTo(0.999, 6);
  });
  it('"99.9" → 0.999（无 % 亦按百分数语义）', () => {
    expect(parsePercentInput('99.9')).toBeCloseTo(0.999, 6);
  });
  it('非法/越界 → null', () => {
    expect(parsePercentInput('abc')).toBeNull();
    expect(parsePercentInput('')).toBeNull();
    expect(parsePercentInput('120')).toBeNull();
    expect(parsePercentInput('-5')).toBeNull();
  });
  it('往返一致：formatPercent(parsePercentInput("99.90%")) === "99.90%"', () => {
    expect(formatPercent(parsePercentInput('99.90%'))).toBe('99.90%');
  });
});
