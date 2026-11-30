/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 *
 * ChatbotStudio 路由兼容壳（2026-11-30 用户裁决：
 * 「点击 AI 工作台的智能体菜单，AI 工作台菜单被覆盖，应跟其他模块一样保留工作台主菜单」）。
 *
 * 原实现把智能体做成独立路由 /chatbot_studio 整页替换 AI 工作台，导致本页自己的
 * 左侧菜单（仪表盘/智能体/逻辑编排/调试台/评估监控/模型工具）消失，与知识/本体/数据
 * 工作台的页内 Tab 形态不一致，且全局标签条会多出一个不属于任何导航项的标签。
 *
 * 现行为：智能体回归 `/#/ai-workbench?tab=chatbotStudio` 页内 Tab；本路由保留为
 * **旧书签兼容重定向**（不删路由根，main.tsx 冻结基线不变），查询串原样透传，
 * 保证历史深链不断。
 */
import { Navigate, useLocation } from 'react-router-dom';

export default function ChatbotStudioRouterPage() {
  const location = useLocation();
  const params = new URLSearchParams(location.search);
  // 强制落到智能体 Tab；其余既有查询参数保留（避免吞掉调用方上下文）
  params.set('tab', 'chatbotStudio');
  return <Navigate to={`/ai-workbench?${params.toString()}`} replace />;
}
