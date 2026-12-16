/**
 * useFullscreen 纯逻辑单测（不依赖 DOM —— 本机 jsdom 在 Node20 下存在
 * @exodus/bytes ESM 兼容问题，组件/hook 渲染级测试暂不可用）。
 * 覆盖：状态迁移 nextFullscreen 与无障碍标签 fullscreenToggleLabel。
 * @license Apache-2.0
 */
import { describe, it, expect } from 'vitest';
import { nextFullscreen, fullscreenToggleLabel } from '../useFullscreen';

describe('nextFullscreen 状态迁移', () => {
  it('toggle 双向翻转', () => {
    expect(nextFullscreen(false, 'toggle')).toBe(true);
    expect(nextFullscreen(true, 'toggle')).toBe(false);
  });

  it('exit 恒归 false（无论当前态）', () => {
    expect(nextFullscreen(false, 'exit')).toBe(false);
    expect(nextFullscreen(true, 'exit')).toBe(false);
  });
});

describe('fullscreenToggleLabel', () => {
  it('全屏态必须报告「退出」，否则报告「全屏」', () => {
    expect(fullscreenToggleLabel(true, '全屏编辑', '退出全屏')).toBe('退出全屏');
    expect(fullscreenToggleLabel(false, '全屏编辑', '退出全屏')).toBe('全屏编辑');
  });
});
