/**
 * RulesPage.executions.test.ts — TASK-008 验收用例（规则执行请求契约）。
 *
 * 说明：组件级渲染用例受本机 jsdom 链缺陷（html-encoding-sniffer→@exodus/bytes
 * ERR_REQUIRE_ESM，vite.config 已登记）阻断，与业务代码无关；因此本用例在 node 环境
 * 对 UI 实际调用的请求构造函数做真实断言（同一函数被组件使用，无平行实现）。
 */
// @vitest-environment node
import { describe, it, expect } from 'vitest';
import { buildExecuteRequest, buildExecutionsUrl, buildRuleDetailUrl } from './RulesPage';

describe('TASK-008 执行请求契约', () => {
  it('POST 到规则执行端点，请求体为解析后的上下文 JSON', () => {
    const { url, init } = buildExecuteRequest('rule-1', '{"amount":20000}');
    expect(url).toContain('/v1/knowledge/rules/rule-1/execute');
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body))).toEqual({ amount: 20000 });
  });

  it('规则 ID 做 URL 编码（防路径注入）', () => {
    const { url } = buildExecuteRequest('a/b?c', '{}');
    expect(url).toContain('/rules/a%2Fb%3Fc/execute');
  });

  it('非法上下文 JSON 显式抛错（不静默当空对象执行）', () => {
    expect(() => buildExecuteRequest('r', '{bad json')).toThrow('invalid-context-json');
  });

  it('执行记录 URL 携带 limit=20（与后端默认一致）', () => {
    expect(buildExecutionsUrl('rule-1')).toContain('/v1/knowledge/rules/rule-1/executions?limit=20');
    expect(buildExecutionsUrl('rule-1', 5)).toContain('limit=5');
  });

  it('规则详情 URL 按来源分通道（三来源各有详情端点）', () => {
    expect(buildRuleDetailUrl('r1', 'ONTOLOGY')).toBe('/api/v1/ecos/rules/r1');
    expect(buildRuleDetailUrl('r1', 'EXPERT')).toBe('/api/v1/knowledge/rules/r1');
    expect(buildRuleDetailUrl('r1', 'COMPLIANCE')).toBe('/api/v1/knowledge/compliance-rules/r1');
  });

  it('详情 URL 的规则 ID 同样做 URL 编码', () => {
    expect(buildRuleDetailUrl('a/b?c', 'EXPERT')).toContain('/rules/a%2Fb%3Fc');
  });
});
