/**
 * businessEntries.test.ts — TASK-010 契约：四业务入口分组。
 *
 * 断言：每组非空、四组并集 == ACTIVE_PAGES（不漏页、不重页、无幽灵页）、
 * i18n 键存在（zh/en 两侧）。
 */
// @vitest-environment node
import { describe, it, expect } from 'vitest';
import { ACTIVE_PAGES, KNOWLEDGE_BUSINESS_ENTRIES } from '../typesAndConstants';
import zh from '../../../locales/knowledge/zh-CN.json';
import en from '../../../locales/knowledge/en.json';

describe('TASK-010 知识工作台四业务入口', () => {
  it('四入口齐备且每组非空', () => {
    expect(KNOWLEDGE_BUSINESS_ENTRIES.length).toBe(4);
    for (const e of KNOWLEDGE_BUSINESS_ENTRIES) {
      expect(e.pages.length).toBeGreaterThan(0);
    }
  });

  it('分组并集 == ACTIVE_PAGES（不漏页、不重页、无幽灵页）', () => {
    const grouped = KNOWLEDGE_BUSINESS_ENTRIES.flatMap(e => [...e.pages]);
    expect(new Set(grouped).size).toBe(grouped.length); // 不重页
    expect([...grouped].sort()).toEqual([...ACTIVE_PAGES].sort()); // 并集相等
  });

  it('入口 i18n 键中英均存在', () => {
    for (const e of KNOWLEDGE_BUSINESS_ENTRIES) {
      expect((zh as Record<string, string>)[e.i18nKey]).toBeTruthy();
      expect((en as Record<string, string>)[e.i18nKey]).toBeTruthy();
    }
  });
});
