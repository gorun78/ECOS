// @vitest-environment node
/**
 * conditionExpr 解析/拼接测试（2026-12-21 属性面板重构批）。
 * 守护：与后端 AgentStudioService.conditionNode 正则同构 —— 构造器生成的串必须可被
 * 后端解析；fixture 覆盖 7 个操作符与带引号/数值/contains 边界。
 * @license Apache-2.0
 */
import { describe, expect, it } from 'vitest';
import {
  CONDITION_OPERATORS,
  buildConditionExpr,
  parseConditionExpr,
  stripQuotes,
} from '../logic-canvas/conditionExpr';

describe('parseConditionExpr', () => {
  it.each([
    ['$.status == "ok"', { key: 'status', operator: '==', value: 'ok' }],
    ['status == "ok"', { key: 'status', operator: '==', value: 'ok' }],
    ['$.count > 10', { key: 'count', operator: '>', value: '10' }],
    ['$.count >= 10', { key: 'count', operator: '>=', value: '10' }],
    ['$.count < 5', { key: 'count', operator: '<', value: '5' }],
    ['$.count <= 5', { key: 'count', operator: '<=', value: '5' }],
    ['$.status != "ok"', { key: 'status', operator: '!=', value: 'ok' }],
    ['$.message contains error', { key: 'message', operator: 'contains', value: 'error' }],
    ["$.status == 'ok'", { key: 'status', operator: '==', value: 'ok' }],
    ['  $.data.total >= 100  ', { key: 'data.total', operator: '>=', value: '100' }],
  ])('解析 %s', (expr, expected) => {
    expect(parseConditionExpr(expr)).toEqual(expected);
  });

  it.each([
    [''],
    ['!!!bad'],
    ['justatext'],
    ['$. == "ok"'],
    ['$.status = "ok"'],
    [null],
    [undefined],
  ])('非法输入 %s 返回 null', (expr) => {
    expect(parseConditionExpr(expr as string)).toBeNull();
  });

  // 后端正则 \s*(.+)\s*$ 允许右值含未闭合引号（能解析但语义可疑）；
  // 前端保持同构解析，引号完整性交给后端比较时的 stripQuotes 兜底，不在此处加严。
  it('未闭合引号仍可解析（与后端正则同构）', () => {
    expect(parseConditionExpr('$.status == "ok')).toEqual({ key: 'status', operator: '==', value: '"ok' });
  });
});

describe('buildConditionExpr', () => {
  it('7 个操作符全部可往返', () => {
    for (const op of CONDITION_OPERATORS) {
      const value = op === 'contains' ? 'error' : '3';
      const expr = buildConditionExpr({ key: 'status', operator: op, value });
      expect(parseConditionExpr(expr)).toEqual({ key: 'status', operator: op, value });
    }
  });

  it('字符串右值加双引号、数值不加', () => {
    expect(buildConditionExpr({ key: 'k', operator: '==', value: 'abc' })).toBe('$.k == "abc"');
    expect(buildConditionExpr({ key: 'k', operator: '==', value: '42' })).toBe('$.k == 42');
    expect(buildConditionExpr({ key: 'k', operator: '>=', value: '3.5' })).toBe('$.k >= 3.5');
  });

  it('contains 不加引号', () => {
    expect(buildConditionExpr({ key: 'msg', operator: 'contains', value: 'err' })).toBe('$.msg contains err');
  });

  it('缺 key 或 operator 返回空串', () => {
    expect(buildConditionExpr({ key: '', operator: '==', value: 'x' })).toBe('');
    expect(buildConditionExpr({ key: 'k', value: 'x' })).toBe('');
  });
});

describe('stripQuotes', () => {
  it.each([
    ['"ok"', 'ok'],
    ["'ok'", 'ok'],
    ['ok', 'ok'],
    ['"', '"'],
    ['', ''],
  ])('%s → %s', (input, expected) => {
    expect(stripQuotes(input)).toBe(expected);
  });
});
