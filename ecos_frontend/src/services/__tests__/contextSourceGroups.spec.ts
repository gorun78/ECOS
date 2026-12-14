// @vitest-environment node
/**
 * 上下文来源四组口径（2026-12-14 用户裁决）：
 * 本体 / 非图谱知识 / 规则 / 认知四组；KNOWLEDGE_BASE（库聚合）与 KNOWLEDGE（单篇）
 * 同属非图谱知识组——它们只是读取粒度不同，不是两个来源类别。
 */
import { describe, expect, it } from 'vitest';
import { CONTEXT_SOURCE_GROUPS, CONTEXT_OTHER_SOURCE_TYPES, CONTEXT_SOURCE_TYPES, contextGroupOf } from '../cognitiveClient';
import zh from '../../locales/workspace/zh-CN.json';
import en from '../../locales/workspace/en.json';

describe('上下文来源四组', () => {
  it('恰好四组，顺序 = 本体 / 非图谱知识 / 规则 / 认知', () => {
    expect(CONTEXT_SOURCE_GROUPS.map((g) => g.group)).toEqual(['ONTOLOGY', 'KNOWLEDGE', 'RULE', 'COGNITIVE']);
  });

  it('知识库与单篇文章同组；数据面归本体组', () => {
    expect(contextGroupOf('KNOWLEDGE_BASE')).toBe('KNOWLEDGE');
    expect(contextGroupOf('KNOWLEDGE')).toBe('KNOWLEDGE');
    expect(contextGroupOf('ONTOLOGY')).toBe('ONTOLOGY');
    expect(contextGroupOf('ONTOLOGY_DATA')).toBe('ONTOLOGY');
    expect(contextGroupOf('RULE')).toBe('RULE');
    expect(contextGroupOf('COGNITIVE')).toBe('COGNITIVE');
  });

  it('DATA_ASSET / CAPABILITY 不入四组，但保留为高级手选', () => {
    expect(contextGroupOf('DATA_ASSET')).toBeNull();
    expect(contextGroupOf('CAPABILITY')).toBeNull();
    expect([...CONTEXT_OTHER_SOURCE_TYPES]).toEqual(['DATA_ASSET', 'CAPABILITY']);
  });

  it('四组 ∪ 其他 = 全量 sourceType 词表，无遗漏无重复', () => {
    const grouped = CONTEXT_SOURCE_GROUPS.flatMap((g) => [...g.sourceTypes]);
    const all = [...grouped, ...CONTEXT_OTHER_SOURCE_TYPES];
    expect(all.length).toBe(CONTEXT_SOURCE_TYPES.length);
    expect(new Set(all).size).toBe(all.length);
    for (const st of CONTEXT_SOURCE_TYPES) expect(all).toContain(st);
  });

  it('组标签 i18n 中英齐备', () => {
    const keys = ['workspace.ctx.group.ontology', 'workspace.ctx.group.knowledge', 'workspace.ctx.group.rule',
      'workspace.ctx.group.cognitive', 'workspace.ctx.group.other'];
    for (const k of keys) {
      expect((zh as Record<string, string>)[k], `zh 缺 ${k}`).toBeTruthy();
      expect((en as Record<string, string>)[k], `en 缺 ${k}`).toBeTruthy();
    }
  });
});
