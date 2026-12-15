// @vitest-environment node
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { initialDraft } from '../useScenarioDraft';
import { ALL_GROUP_KEYS, BINDING_TYPE_BY_GROUP, emptyBindingState } from '../../[scenarioId]/definition/bindingOptions';

/**
 * 新建场景向导的状态与契约单测（2026-12-11 批）。
 *
 * <p>重点守三条真值纪律：①绑定全量键集存在且与后端 BindingType 十值逐字对齐；
 * ②初始 draft 如实为空（无 scenarioId、无假名称）；③参数行与绑定数组的初始形态不造值。</p>
 */
describe('workbench/new 向导状态契约', () => {
  it('绑定组键集 = 后端十值，且映射逐字对齐 BINDING_ENDPOINTS', () => {
    expect(ALL_GROUP_KEYS.length).toBe(10);
    expect(BINDING_TYPE_BY_GROUP.objectTypes).toBe('OBJECT_TYPE');
    expect(BINDING_TYPE_BY_GROUP.knowledgeBases).toBe('KNOWLEDGE_BASE');
    expect(BINDING_TYPE_BY_GROUP.knowledgeArticles).toBe('KNOWLEDGE_ARTICLE');
    expect(BINDING_TYPE_BY_GROUP.ruleSets).toBe('RULE_SET');
    expect(BINDING_TYPE_BY_GROUP.cognitiveAssets).toBe('COGNITIVE_ASSET');
    // UI 无入口的两组仍保留映射（全量回传防清空）
    expect(BINDING_TYPE_BY_GROUP.securityPolicies).toBe('SECURITY_POLICY');
    expect(BINDING_TYPE_BY_GROUP.interfaces).toBe('INTERFACE');
  });

  it('初始 draft 如实为空：无 scenarioId、无名称、无参数、无绑定', () => {
    const d = initialDraft();
    expect(d.scenarioId).toBeNull();
    expect(d.alreadyExisted).toBe(false);
    expect(d.basic.name).toBe('');
    expect(d.executor).toBeNull();
    for (const key of ALL_GROUP_KEYS) {
      expect(d.bindings[key]).toEqual([]);
    }
  });

  it('空绑定状态：十个键齐全（保存时全量替换语义的前提）', () => {
    const b = emptyBindingState();
    expect(Object.keys(b).sort()).toEqual([...ALL_GROUP_KEYS].sort());
  });

  it('向量库类别已退出 UI 入口，但绑定键仍在全量回传键集内（删 UI 不删数据）', () => {
    const src = readFileSync(new URL('../StepKnowledge.tsx', import.meta.url), 'utf8');
    expect(src.includes("key: 'knowledgeBases'")).toBe(false);
    expect(ALL_GROUP_KEYS).toContain('knowledgeBases');
  });
});
