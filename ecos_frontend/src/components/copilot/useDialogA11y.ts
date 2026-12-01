/**
 * 对话框可访问性 hook（P0-1 拆分件）：Esc 关闭 + Tab 焦点陷阱 + 打开时自动聚焦。
 *
 * <p>旧实现三条全无（`V-COP-002` 假绿根因）。焦点集合用一次性选择器枚举，
 * 首/末元素环绕，Shift+Tab 在首位时回绕到末位。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useEffect, type RefObject } from 'react';

const FOCUSABLE_SELECTOR =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

export function useDialogA11y(
  isOpen: boolean,
  rootRef: RefObject<HTMLElement | null>,
  onClose: () => void,
): void {
  // Esc 关闭 + Tab 环绕
  useEffect(() => {
    if (!isOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
        return;
      }
      if (e.key !== 'Tab') return;
      const root = rootRef.current;
      if (!root) return;
      const focusables = root.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR);
      if (focusables.length === 0) return;
      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      const active = document.activeElement as HTMLElement | null;
      if (e.shiftKey && (active === first || !root.contains(active))) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && active === last) {
        e.preventDefault();
        first.focus();
      }
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [isOpen, rootRef, onClose]);

  // 打开时聚焦首个可交互元素
  useEffect(() => {
    if (!isOpen) return;
    const root = rootRef.current;
    const target = root?.querySelector<HTMLElement>('button, textarea, input');
    target?.focus();
  }, [isOpen, rootRef]);
}
