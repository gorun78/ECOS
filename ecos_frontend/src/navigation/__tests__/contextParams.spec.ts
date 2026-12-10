// @vitest-environment node
/**
 * contextParams.spec.ts — 跨工作台上下文契约单源回归（2026-12-07 A 批）。
 *
 * <p>口径：接收方只认白名单值（ctx=workbench、scenarioTab 三枚举、
 * focus 十绑定组），任一非法即当作「无上下文」（不渲染 chip、不猜）。
 * 发送侧 buildContextLink 必须保留目标路由自身 query。</p>
 */
import { describe, expect, it } from 'vitest';
import {
  parseContext,
  buildReturnLink,
  buildContextLink,
  CONTEXT_FOCUS_VALUES,
} from '../contextParams';

describe('parseContext 白名单校验', () => {
  it('合法四参全部解析', () => {
    const ctx = parseContext(new URLSearchParams(
      'ctx=workbench&scenarioId=sc-001&scenarioTab=run&focus=datasets',
    ));
    expect(ctx).toEqual({ ctx: 'workbench', scenarioId: 'sc-001', scenarioTab: 'run', focus: 'datasets' });
  });

  it('缺 ctx 或 ctx 非法 → null（不渲染 chip）', () => {
    expect(parseContext(new URLSearchParams('scenarioId=sc-001'))).toBeNull();
    expect(parseContext(new URLSearchParams('ctx=decision&scenarioId=sc-001'))).toBeNull();
  });

  it('缺 scenarioId 或含非法字符 → null', () => {
    expect(parseContext(new URLSearchParams('ctx=workbench'))).toBeNull();
    expect(parseContext(new URLSearchParams('ctx=workbench&scenarioId=a%20b%2F..'))).toBeNull();
  });

  it('scenarioTab 非法值回落 definition（保守缺省）', () => {
    const ctx = parseContext(new URLSearchParams('ctx=workbench&scenarioId=sc-1&scenarioTab=hack'));
    expect(ctx?.scenarioTab).toBe('definition');
  });

  it('focus 非法值丢弃（不猜）', () => {
    const ctx = parseContext(new URLSearchParams('ctx=workbench&scenarioId=sc-1&focus=whatever'));
    expect(ctx).not.toBeNull();
    expect(ctx?.focus).toBeUndefined();
  });

  it('focus 十绑定组枚举全覆盖', () => {
    for (const f of CONTEXT_FOCUS_VALUES) {
      const ctx = parseContext(new URLSearchParams(`ctx=workbench&scenarioId=sc-1&focus=${f}`));
      expect(ctx?.focus, f).toBe(f);
    }
  });

  it('普通对象入参同样可解析', () => {
    const ctx = parseContext({ ctx: 'workbench', scenarioId: 'sc-9', scenarioTab: 'research', focus: null });
    expect(ctx).toEqual({ ctx: 'workbench', scenarioId: 'sc-9', scenarioTab: 'research', focus: undefined });
  });
});

describe('buildReturnLink / buildContextLink', () => {
  it('回跳链接带 tab 与 focus', () => {
    const link = buildReturnLink({ ctx: 'workbench', scenarioId: 'sc-1', scenarioTab: 'definition', focus: 'aiAgents' });
    expect(link).toBe('/workbench/sc-1?tab=definition&focus=aiAgents');
  });

  it('发送侧保留目标路由自身 query', () => {
    const link = buildContextLink('/knowledge_view?page=govern', { scenarioId: 'sc-2', scenarioTab: 'definition', focus: 'knowledgeBases' });
    const q = new URLSearchParams(link.split('?')[1]);
    expect(link.startsWith('/knowledge_view?')).toBe(true);
    expect(q.get('page')).toBe('govern');
    expect(q.get('ctx')).toBe('workbench');
    expect(q.get('scenarioId')).toBe('sc-2');
    expect(q.get('focus')).toBe('knowledgeBases');
  });

  it('发送→接收闭环：buildContextLink 产物可被 parseContext 还原', () => {
    const link = buildContextLink('/ai-workbench?tab=chatbotStudio', { scenarioId: 'sc-3', scenarioTab: 'run', focus: 'aiAgents' });
    const ctx = parseContext(new URLSearchParams(link.split('?')[1]));
    expect(ctx).toEqual({ ctx: 'workbench', scenarioId: 'sc-3', scenarioTab: 'run', focus: 'aiAgents' });
  });
});
