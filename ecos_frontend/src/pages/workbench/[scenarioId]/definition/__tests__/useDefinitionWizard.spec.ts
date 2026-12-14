// @vitest-environment node
import { describe, expect, it } from 'vitest';
import { draftFromDefinition } from '../useDefinitionWizard';
import type { DefinitionVO } from '../../../../../services/scenarioDefinitionClient';

/**
 * 定义页向导的编辑态回填单测（2026-12-12 批）。
 *
 * <p>守三条真值纪律：①bindings 十键全量回填（保存是全量替换，漏一组即清空）；
 * ②执行载体与 runParams 从最新版本 scope.contextConfig 反解，缺失即 null；
 * ③成功标准 DRAFT 版本优先，否则取最大 version。</p>
 */
function def(overrides: Partial<DefinitionVO> = {}): DefinitionVO {
  return {
    scenario: {
      id: 'sc-1',
      name: '测试场景',
      department: '经营部',
      businessGoal: '提升毛利',
      priority: 'HIGH',
      description: '描述文本',
      budget: '100',
    },
    bindings: {
      datasets: ['ds-1'],
      objectTypes: ['ent001'],
      knowledgeBases: ['kb-1'],
      securityPolicies: ['pol-1'],
      interfaces: ['if-1'],
    },
    versions: [
      {
        id: 'bp-1', scenarioId: 'sc-1', version: 1, status: 'RELEASED',
        successCriteria: ['旧标准'],
        scope: { contextConfig: { executor: { type: 'MENTAL_MODEL', code: 'OLD' }, runParams: {} } },
      },
      {
        id: 'bp-2', scenarioId: 'sc-1', version: 2, status: 'DRAFT',
        successCriteria: ['新标准A', '新标准B'],
        scope: {
          contextConfig: {
            executor: { type: 'MENTAL_MODEL', code: 'FIRST_PRINCIPLES' },
            runParams: { year: { value: '2027', description: '核算年度' }, branch: '华东' },
          },
        },
      },
    ],
    currentVersion: '2',
    ...overrides,
  } as DefinitionVO;
}

describe('定义页向导 draftFromDefinition 回填', () => {
  it('bindings 十键全量：无入口组（securityPolicies/interfaces/datasets）原样保留', () => {
    const { draft } = draftFromDefinition(def());
    expect(draft.bindings.datasets).toEqual(['ds-1']);
    expect(draft.bindings.objectTypes).toEqual(['ent001']);
    expect(draft.bindings.knowledgeBases).toEqual(['kb-1']);
    expect(draft.bindings.securityPolicies).toEqual(['pol-1']);
    expect(draft.bindings.interfaces).toEqual(['if-1']);
    // 未绑定组为空数组（不是 undefined——保存 flatMap 依赖数组）
    expect(draft.bindings.pipelines).toEqual([]);
    expect(draft.bindings.aiAgents).toEqual([]);
    expect(draft.bindings.ruleSets).toEqual([]);
  });

  it('执行载体与参数：取 DRAFT 版本 scope.contextConfig，行形态两种都解', () => {
    const { draft } = draftFromDefinition(def());
    expect(draft.executor?.code).toBe('FIRST_PRINCIPLES');
    expect(draft.executor?.type).toBe('MENTAL_MODEL');
    const rows = draft.executor?.runParams ?? [];
    expect(rows.find((r) => r.name === 'year')).toEqual({ name: 'year', value: '2027', description: '核算年度' });
    expect(rows.find((r) => r.name === 'branch')).toEqual({ name: 'branch', value: '华东', description: '' });
  });

  it('成功标准：DRAFT 优先于 RELEASED（不是取最大 version 之外的旧值）', () => {
    const { draft } = draftFromDefinition(def());
    expect(draft.basic.successCriteriaText).toBe('新标准A\n新标准B');
  });

  it('基本字段与 budget 回填；无 definition 时安全的空骨架', () => {
    const { draft, budget } = draftFromDefinition(def());
    expect(draft.basic.name).toBe('测试场景');
    expect(draft.basic.priority).toBe('HIGH');
    expect(draft.basic.description).toBe('描述文本');
    expect(budget).toBe('100');

    const empty = draftFromDefinition(null);
    expect(empty.draft.basic.name).toBe('');
    expect(empty.draft.executor).toBeNull();
    expect(Object.values(empty.draft.bindings).every((arr) => arr.length === 0)).toBe(true);
    expect(empty.budget).toBe('');
  });

  it('scope 为脏数据（非对象/缺 executor）时 executor 为 null，不造值', () => {
    const broken = def({
      versions: [
        { id: 'bp-x', scenarioId: 'sc-1', version: 3, status: 'DRAFT', scope: 'not-an-object' },
      ] as unknown as DefinitionVO['versions'],
    });
    expect(draftFromDefinition(broken).draft.executor).toBeNull();
  });
});
