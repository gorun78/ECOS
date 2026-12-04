/**
 * cognitiveAssetRouting.test.ts — TASK-009 前端契约（资产类 → 解析路由分流）。
 *
 * 背景：assets/{id}/resolve 后端 parseRef 只认 bel/hyp/mod 前缀，
 * DECISION_BASIS 行直调必 400；本测试钉死分流规则（同一函数 UI 与测试共用）。
 */
// @vitest-environment node
import { describe, it, expect } from 'vitest';
import {
  resolveRouteFor,
  projectDecisionBasisDetail,
  normalizeAssetRows,
  PENDING_GOVERNED_CLASSES,
} from '../cognitiveAsset';

describe('TASK-009 资产类解析路由', () => {
  it('BELIEF/HYPOTHESIS/MODEL 走 assets resolve 前缀路由', () => {
    expect(resolveRouteFor('BELIEF')).toBe('asset-resolve');
    expect(resolveRouteFor('HYPOTHESIS')).toBe('asset-resolve');
    expect(resolveRouteFor('MODEL')).toBe('asset-resolve');
  });

  it('DECISION_BASIS 走独立只读端点（resolve 前缀不认决策 id）', () => {
    expect(resolveRouteFor('DECISION_BASIS')).toBe('decision-basis');
  });

  it('未支持/缺省类返回 null（不发必败请求）', () => {
    expect(resolveRouteFor(null)).toBeNull();
    expect(resolveRouteFor(undefined)).toBeNull();
    expect(resolveRouteFor('PATTERN_CASE')).toBeNull();
  });
});

describe('TASK-009 决策依据详情投影', () => {
  it('投影 decsion/cognitiveEvidence 到统一只读视图（缺失即 null/空）', () => {
    const view = projectDecisionBasisDetail({
      decisionId: 'dec-1',
      decision: { id: 'dec-1', category: '年度经营会议决议', scenario: 's', reasoning: 'r', outcome: 'o', decision_maker: 'admin' },
      cognitiveEvidence: { approvals: [{ id: 'a1' }], precedents: [], provenance: [], active_policies: [] },
    });
    expect(view.assetClass).toBe('DECISION_BASIS');
    expect(view.assetId).toBe('dec-1');
    expect(view.category).toBe('年度经营会议决议');
    expect(view.decisionMaker).toBe('admin');
    expect((view.approvals as unknown[]).length).toBe(1);
    expect((view.precedents as unknown[]).length).toBe(0);
  });

  it('空载荷不造默认值', () => {
    const view = projectDecisionBasisDetail(null);
    expect(view.assetId).toBeNull();
    expect(view.category).toBeNull();
    expect((view.approvals as unknown[]).length).toBe(0);
  });
});

describe('TASK-009 决策依据行归一', () => {
  it('label 取 scenario、detail 取 category/reasoning；created_at 进更新时间', () => {
    const rows = normalizeAssetRows(
      [{ id: 'dec-9', scenario: '年底业绩预测', category: '经营决议', reasoning: 'r1', created_at: '2026-12-01T00:00:00' }],
      'DECISION_BASIS',
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].label).toBe('年底业绩预测');
    expect(rows[0].detail).toBe('经营决议');
    expect(rows[0].updatedAt).toBe('2026-12-01T00:00:00');
  });

  it('派生待裁定类清单如实登记（不伪装成已接入类）', () => {
    expect([...PENDING_GOVERNED_CLASSES]).toEqual(['PATTERN_CASE', 'EXPERIENCE', 'RULE', 'PATTERN', 'CASE']);
  });
});
