/**
 * useFullscreen — 布尔态全屏（CSS 级，非浏览器 Fullscreen API）。
 *
 * 关键约束：应用内存在带 transform / backdrop-filter / overflow 的祖先，
 * 会同时把 fixed 的「包含块」与裁剪面锁在祖先内（实测：fixed+w-screen 仍被裁在右栏，
 * 画布只从 444px 涨到 1136px 且整体左偏）。因此全屏内容必须 **Portal 到 document.body**，
 * 再叠加 fixed inset-0，才能脱离祖先包含块真正覆盖视口。
 *
 * @license Apache-2.0
 */

import { useCallback, useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { createPortal } from 'react-dom';

/** 纯状态迁移：toggle 翻转，exit 归位（导出以便 node 环境单测，不依赖 DOM）。 */
export function nextFullscreen(current: boolean, action: 'toggle' | 'exit'): boolean {
  if (action === 'exit') return false;
  return !current;
}

export function useFullscreen() {
  const [fullscreen, setFullscreen] = useState(false);
  const toggle = useCallback(() => setFullscreen((v) => nextFullscreen(v, 'toggle')), []);
  const exit = useCallback(() => setFullscreen(false), []);

  useEffect(() => {
    if (!fullscreen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') exit();
    };
    window.addEventListener('keydown', onKey);
    // 全屏期间锁定页面滚动，防止背景滚动穿透
    const prev = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKey);
      document.body.style.overflow = prev;
    };
  }, [fullscreen, exit]);

  return { fullscreen, toggle, exit };
}

/**
 * 全屏容器：全屏时 Portal 到 body 并 fixed 覆盖视口；否则原位渲染。
 *
 * 位置类（relative h-full ↔ fixed inset-0）由本组件独占管理，调用方 className
 * 只放布局/配色（若再传相对位置类，Tailwind 生成顺序会让 relative 覆盖 fixed）。
 */
export function FullscreenHost({ fullscreen, className, restClassName = 'relative h-full', children }: {
  fullscreen: boolean;
  className: string;
  /** 原位态的附加位置类；默认 relative h-full，弹窗类可传 ''。 */
  restClassName?: string;
  children: ReactNode;
}) {
  if (!fullscreen) return <div className={`${restClassName} ${className}`}>{children}</div>;
  return createPortal(
    <div className={`fixed inset-0 z-[100] ${className}`}>{children}</div>,
    document.body
  );
}

/** 全屏/退出全屏按钮的无障碍标签（全屏态必须报告「退出」而非仍报「全屏」）。 */
export function fullscreenToggleLabel(fullscreen: boolean, enterText: string, exitText: string): string {
  return fullscreen ? exitText : enterText;
}
