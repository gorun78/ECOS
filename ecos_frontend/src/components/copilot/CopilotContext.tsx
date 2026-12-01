/**
 * Copilot 共享开合上下文（P2 双实现收敛）。
 *
 * <p>背景：`components/CopilotPanel.tsx` 是 Copilot 的旧内嵌面板实现，走匿名腿
 * （`rawAnonUrlFetch`）经 gateway 必 401，且 `sources` 字段从未渲染；业务工作台与
 * 场景管理页各挂一份，与 Topbar 的抽屉形成「同一能力两套实现」。2026-11-30 按方案
 * P2-1 收敛：删除旧面板，两个宿主改为**唤起同一个抽屉**（本 Context）。</p>
 *
 * <p>Provider 由 `App.tsx` 提供（抽屉也在那里渲染），页面侧只需 `useCopilot().open()`。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { createContext, useContext } from 'react';

export interface CopilotControl {
  /** 打开抽屉（幂等） */
  open: () => void;
  /** 关闭抽屉 */
  close: () => void;
  /** 当前是否打开 */
  isOpen: boolean;
}

const NOOP: CopilotControl = {
  open: () => {},
  close: () => {},
  isOpen: false,
};

export const CopilotContext = createContext<CopilotControl>(NOOP);

/** 页面侧取用；未包 Provider 时返回 no-op（不抛错，避免拖垮整页渲染）。 */
export function useCopilot(): CopilotControl {
  return useContext(CopilotContext);
}
