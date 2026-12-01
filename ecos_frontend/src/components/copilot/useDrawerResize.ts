/**
 * 抽屉拖宽 hook（P0-3 拆分件）。
 *
 * <p>§八.2 明禁 `window.innerWidth/innerHeight` 做断点与布局（响应式一律 `useMediaQuery`）。
 * 因此宽度**只由「起始宽度 + 鼠标水平位移」推导**，不读视口尺寸：
 * 向左拖变宽、向右拖变窄；双击手柄恢复默认。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useCallback, useEffect, useRef, useState } from 'react';

export const WIDTH_MIN_PX = 320;
export const WIDTH_MAX_PX = 720;
export const WIDTH_DEFAULT_PX = 384;
/** CSS 变量名：与 clamp 表达式共用，避免两处漂移 */
export const COPILOT_WIDTH_VAR = '--copilot-w';

export interface DrawerResize {
  width: number;
  resizing: boolean;
  /** 宽度样式：移动端 100%，桌面 clamp(320, var, 720) */
  widthStyle: React.CSSProperties | { width: string };
  /** 手柄按下：记录起点快照 */
  startResize: (e: React.MouseEvent) => void;
  /** 双击复位 */
  resetWidth: () => void;
}

export function useDrawerResize(isMobile: boolean): DrawerResize {
  const [width, setWidth] = useState(WIDTH_DEFAULT_PX);
  const [resizing, setResizing] = useState(false);
  const startRef = useRef<{ x: number; width: number }>({ x: 0, width: WIDTH_DEFAULT_PX });

  useEffect(() => {
    if (!resizing) return;
    const startX = startRef.current.x;
    const startWidth = startRef.current.width;
    const onMove = (e: MouseEvent) => {
      const next = Math.round(startWidth + (startX - e.clientX));
      setWidth(Math.max(WIDTH_MIN_PX, Math.min(WIDTH_MAX_PX, next)));
    };
    const onUp = () => setResizing(false);
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
    document.body.style.cursor = 'col-resize';
    document.body.style.userSelect = 'none';
    return () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
      document.body.style.cursor = '';
      document.body.style.userSelect = '';
    };
  }, [resizing]);

  const startResize = useCallback((e: React.MouseEvent) => {
    startRef.current = { x: e.clientX, width };
    setResizing(true);
  }, [width]);

  const resetWidth = useCallback(() => setWidth(WIDTH_DEFAULT_PX), []);

  const widthStyle = isMobile
    ? { width: '100%' }
    : ({
        [COPILOT_WIDTH_VAR]: `${width}px`,
        width: `clamp(${WIDTH_MIN_PX}px, var(${COPILOT_WIDTH_VAR}), ${WIDTH_MAX_PX}px)`,
      } as React.CSSProperties);

  return { width, resizing, widthStyle, startResize, resetWidth };
}
