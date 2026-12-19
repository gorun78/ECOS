/**
 * flatPages.test.ts — 2026-12-18 知识工作台重组契约：6 平铺页（分组取消）。
 *
 * 断言：ACTIVE_PAGES 恰为 6 项且顺序固定；每页 i18n 键中英双份存在；
 * 旧页（extract/govern）不再出现；旧深链经 LEGACY_PAGE_REDIRECTS 兜底。
 */
// @vitest-environment node
import { describe, it, expect } from 'vitest';
import { ACTIVE_PAGES, ACTIVE_PAGE_I18N_KEYS, LEGACY_PAGE_REDIRECTS } from '../typesAndConstants';
import zh from '../../../locales/knowledge/zh-CN.json';
import en from '../../../locales/knowledge/en.json';

describe('知识工作台 6 平铺页（2026-12-18 重组）', () => {
  it('ACTIVE_PAGES 恰为 6 项且顺序固定', () => {
    expect(ACTIVE_PAGES).toEqual(['overview', 'assets', 'graph', 'wiki', 'rules', 'cognitive_asset']);
  });

  it('抽取/治理去页化：旧页不在 ACTIVE_PAGES', () => {
    expect(ACTIVE_PAGES as readonly string[]).not.toContain('extract');
    expect(ACTIVE_PAGES as readonly string[]).not.toContain('govern');
  });

  it('旧深链兜底映射（extract→graph、govern→overview）', () => {
    expect(LEGACY_PAGE_REDIRECTS.extract).toBe('graph');
    expect(LEGACY_PAGE_REDIRECTS.govern).toBe('overview');
  });

  it('每页 i18n 键中英双份存在', () => {
    for (const page of ACTIVE_PAGES) {
      const key = ACTIVE_PAGE_I18N_KEYS[page];
      expect((zh as Record<string, string>)[key], `zh missing ${key}`).toBeTruthy();
      expect((en as Record<string, string>)[key], `en missing ${key}`).toBeTruthy();
    }
  });
});
