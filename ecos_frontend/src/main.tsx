import { StrictMode, lazy, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { HashRouter, Routes, Route, Navigate, useLocation } from 'react-router-dom';
import './index.css';

/**
 * `#/knowledge` 旧入口 → `#/knowledge_view` 正主入口单源重定向（W196 收口，
 * 检视报告 H 组：双入口同渲染 = 「单入口」失实）。knowledge_view 是 navConfig
 * 唯一 tabbable id、Topbar 面包屑分支与 pages/knowledge 内部深链的锚点；
 * 重定向保留 `?page=…` 查询串，既有深链不断。
 */
function KnowledgeLegacyRedirect() {
  const location = useLocation();
  return <Navigate to={`/knowledge_view${location.search}`} replace />;
}

// Keep core shell, auth + providers eager (first-paint critical path).
import App from './App.tsx';
import RequireAuth from './components/RequireAuth.tsx';
import Login from './pages/Login.tsx';
import NoAccessPage from './pages/NoAccess.tsx';
import { LanguageProvider } from './components/LanguageContext.tsx';
import { ThemeProvider } from './components/ThemeContext.tsx';
import { ToastProvider, showToastGlobal } from './components/common/Toast';

// Per-route lazy-loaded feature pages (50 routes → ~50 chunks)
const CognitiveOperatingSystem = lazy(() => import('./pages/CognitiveOperatingSystem.tsx'));
const OperationalApps = lazy(() => import('./pages/OperationalApps.tsx'));
const MonitoringCenter = lazy(() => import('./pages/MonitoringCenter.tsx'));
const OntologyWorkbenchLayoutStandalone = lazy(
  () => import('./pages/OntologyWorkbenchLayout.tsx').then(m => ({ default: m.OntologyWorkbenchLayoutStandalone }))
);
const DataWorkbenchLayoutStandalone = lazy(
  () => import('./pages/DataWorkbenchLayout.tsx').then(m => ({ default: m.DataWorkbenchLayoutStandalone }))
);
const BusinessWorkbenchLayoutStandalone = lazy(
  () => import('./pages/business-workbench/BusinessWorkbenchLayout.tsx').then(m => ({ default: m.BusinessWorkbenchLayoutStandalone }))
);
const AgentMesh = lazy(() => import('./pages/AgentMesh.tsx'));
const AgentBuilder = lazy(() => import('./pages/AgentBuilder.tsx'));
const AgentTestConsole = lazy(() => import('./pages/AgentTestConsole.tsx'));
const ObjectExplorer = lazy(() => import('./pages/ObjectExplorer.tsx'));
const WorldModelViewer = lazy(() => import('./pages/WorldModelViewer.tsx'));
const CaseLibrary = lazy(() => import('./components/CaseLibraryView.tsx'));
const AlertPanel = lazy(() => import('./components/AlertPanel.tsx'));
const MarketplaceBrowser = lazy(() => import('./pages/MarketplaceBrowser.tsx'));
const UserManagement = lazy(() => import('./pages/UserManagement.tsx'));
const BizDashboard = lazy(() => import('./pages/BizDashboard.tsx'));
const ProjectTracker = lazy(() => import('./pages/ProjectTracker.tsx'));
const ContractManager = lazy(() => import('./pages/ContractManager.tsx'));
const OperationsDashboard = lazy(() => import('./pages/OperationsDashboard.tsx'));
const KanbanBoard = lazy(() => import('./pages/KanbanBoard.tsx'));
// W196 收口（报告 H 组死 lazy）：DataLineage / SystemDictionary 在本路由表零引用
// —— 两页由 data-workbench / knowledge 子树以静态 import 直接挂载（见
// pages/data-workbench/tabs/DataLineageTab.tsx、pages/knowledge/tabs/GlossaryTab.tsx），
// 此处 lazy 声明删除不断链；页面文件保留不动。
const DictManager = lazy(() => import('./pages/DictManager.tsx'));
const SystemConfigManager = lazy(() => import('./pages/SystemConfigManager.tsx'));
const SecurityCenter = lazy(() => import('./pages/security-center/SecurityCenterLayout'));
const TelemetryViewer = lazy(() => import('./pages/TelemetryViewer.tsx'));
const TokenDashboard = lazy(() => import('./pages/TokenDashboard.tsx'));
const TenantManager = lazy(() => import('./pages/TenantManager.tsx'));
const KnowledgeView = lazy(() => import('./pages/KnowledgeView.tsx'));
const GraphExplorerView = lazy(() => import('./pages/GraphExplorerView.tsx'));
const GuardrailsView = lazy(() => import('./pages/GuardrailsView.tsx'));
const AIWorkbench = lazy(() => import('./pages/aiworkbench/index.tsx'));
const ChatbotStudioRouterPage = lazy(() => import('./pages/aiworkbench/ChatbotStudioRouterPage.tsx'));
const WorkshopView = lazy(() => import('./pages/WorkshopView.tsx'));
const ScenarioManagementView = lazy(() => import('./pages/ScenarioManagementView.tsx'));
const CognitiveWorkbench = lazy(() => import('./pages/CognitiveWorkbench.tsx'));
// F07-06 workbench 3-tier IA
const WorkbenchHome = lazy(() => import('./pages/workbench/index.tsx'));
const WorkbenchScenarioDetail = lazy(() => import('./pages/workbench/[scenarioId]/index.tsx'));
// 2026-12-11：新建场景四步向导（独立整页路由，替代原 NewScenarioModal）
const WorkbenchScenarioNew = lazy(() => import('./pages/workbench/new/index.tsx'));
const WorkbenchForecast = lazy(() => import('./pages/workbench/[scenarioId]/forecast.tsx'));
const WorkbenchDecisions = lazy(() => import('./pages/workbench/[scenarioId]/decisions.tsx'));
const WorkbenchScenarioEngine = lazy(() => import('./pages/workbench/scenario-engine/index.tsx'));
const NotFoundWorkbench = lazy(() => import('./pages/workbench/NotFoundWorkbench.tsx'));
const DataQualityDashboard = lazy(() => import('./pages/DataQualityDashboard.tsx'));
const GatewayDiagnosticsPage = lazy(() => import('./pages/platform/GatewayDiagnosticsPage.tsx'));
const AlertsPage = lazy(() => import('./pages/platform/AlertsPage.tsx'));
// 2026-10-14 菜单重构（用户裁决）：总览/资源概览/控制面板 三页对
// 2026-11-20：首页改为原型 v2 形态的经营决策工作空间（任务优先），原 DecisionBoard 拆分迁入
const DecisionWorkspace = lazy(() => import('./pages/decision/DecisionWorkspace.tsx'));
const DecisionMindList = lazy(() => import('./pages/decision/DecisionMindList.tsx'));
const DecisionMindDetail = lazy(() => import('./pages/decision/DecisionMindDetail.tsx'));
const ResourceCenter = lazy(() => import('./pages/ResourceCenter.tsx'));
const PlatformGovernance = lazy(() => import('./pages/PlatformGovernance.tsx'));
// EngineMonitor + CognitiveEngineView are imported once eagerly because
// lazy() can't pass static props at import site.
const EngineMonitor = lazy(() => import('./pages/EngineMonitor.tsx'));
const CognitiveEngineView = lazy(() => import('./pages/CognitiveEngineView.tsx'));
const AsyncTaskCenterView = lazy(() => import('./pages/AsyncTaskCenterView'));
const SandboxCanvas = lazy(() => import('./pages/scenario-sandbox/SandboxCanvas.tsx'));

// Bridge for <Route element={...}>'s props with useParams (scenario-sandbox/:scenarioId)
import { useParams } from 'react-router-dom';
function SandboxRouteWrapper() {
  const { scenarioId } = useParams<{ scenarioId: string }>();
  return <SandboxCanvas scenarioId={scenarioId ?? ''} />;
}

// Suspense fallback — spinner shown while any lazy chunk is downloading
function RouteFallback() {
  return (
    <div className="h-full flex items-center justify-center">
      <div className="h-6 w-6 animate-spin rounded-full border-2 border-current border-t-transparent opacity-60" />
    </div>
  );
}

// Bridge for <Route element={...}>'s props — React.lazy can't be applied to
// a JSX element with static props (it doesn't accept props on import), so
// wrap each eager-props route in a thin component.
function EngineMonitorRoute({ engine }: { engine: string }) {
  return (
    <Suspense fallback={<RouteFallback />}>
      {/* eslint-disable-next-line @typescript-eslint/no-explicit-any */}
      <EngineMonitor engine={engine} {...({} as any)} />
    </Suspense>
  );
}

function TasksCenterRoute() {
  return (
    <Suspense fallback={<RouteFallback />}>
      <AsyncTaskCenterView
        showToast={(type, msg) => showToastGlobal(type, msg)}
        onViewModeChange={() => {}}
      />
    </Suspense>
  );
}

createRoot(document.getElementById('root')!).render(
  <LanguageProvider>
  <StrictMode>
    <HashRouter>
        <ThemeProvider>
          <ToastProvider>
          <Suspense fallback={<RouteFallback />}>
            <Routes>
              <Route path="/login" element={<Login />} />
              <Route path="/no-access" element={<NoAccessPage />} />
              <Route
                element={
                  <RequireAuth>
                    <App />
                  </RequireAuth>
                }
              >
                {/* 总览 — 2026-10-14 用户裁决：登录首页改为直接进入决策面板；
                    认知蓝图（CognitiveOperatingSystem）保留在 /mission_control 可达，
                    不在首页渲染。index 根仍为 Navigate 重定向（红线：路由根只增不删）。 */}
                <Route index element={<Navigate to="/decision" replace />} />
                <Route path="decision" element={<DecisionWorkspace />} />
                <Route path="decision/cognition" element={<CognitiveWorkbench />} />
                {/* R4 Mind 治理（差距分析 P0-6 / B3-c）：列表 + 详情（三轴 + 候选闸门） */}
                <Route path="decision/mind" element={<DecisionMindList />} />
                <Route path="decision/mind/:mindId" element={<DecisionMindDetail />} />
                <Route path="mission_control" element={<CognitiveOperatingSystem />} />
                <Route path="monitor" element={<MonitoringCenter />} />
                {/* 业务应用 */}
                <Route path="biz_dashboard" element={<BizDashboard />} />
                <Route path="project_tracker" element={<ProjectTracker />} />
                <Route path="contract_manager" element={<ContractManager />} />
                <Route path="ops_dashboard" element={<OperationsDashboard />} />
                <Route path="ops_apps" element={<OperationalApps />} />
                <Route path="marketplace" element={<MarketplaceBrowser />} />
                {/* 资源概览：本体→数据→知识→认知 四 Tab 融合（2026-10-14 菜单重构） */}
                <Route path="resource-center" element={<ResourceCenter />} />
                {/* D · 数据层 */}
                <Route path="objects" element={<ObjectExplorer />} />
                {/* I · 信息层 — 本体工作台 (单页，内部分区切换) */}
                <Route path="ontology_workbench" element={<OntologyWorkbenchLayoutStandalone />} />
                <Route path="business-workbench" element={<BusinessWorkbenchLayoutStandalone />} />
                {/* 数据工作台 */}
                <Route path="data-workbench" element={<DataWorkbenchLayoutStandalone />} />
                {/* PMO-48-A T5: 数据质量中心(独立顶级路由, 不在 DataWorkbenchLayout 内 Tab, 与 /business-workbench 同级, Topbar 有菜单入口) */}
                <Route path="dq_dashboard" element={<DataQualityDashboard />} />
                {/* 平台控制台: 网关诊断 (L3+) + 告警/DLQ 控制台 (L2+/L3+) */}
                <Route path="gateway-diagnostics" element={<GatewayDiagnosticsPage />} />
                <Route path="alerts-center" element={<AlertsPage />} />
                {/* Legacy redirects (T6: 死代码清理 — 本体工作台/业务工作台死页面重定向)
                    旧路由统一 Navigate 重定向到 /ontology_workbench (主工作台入口, hash #/ontology_workbench)
                    对应死页面源文件 (OntologyDesigner / OntologyExplorer / DomainDesignerView /
                    OntologyObjectBrowser / KnowledgeGraphPage) 保留在 src/pages 下, 不再 import */}
                <Route path="domains" element={<Navigate to="/ontology_workbench" replace />} />
                <Route path="domain_designer" element={<Navigate to="/ontology_workbench" replace />} />
                <Route path="ontology" element={<Navigate to="/ontology_workbench" replace />} />
                <Route path="ontology_designer" element={<Navigate to="/ontology_workbench" replace />} />
                <Route path="knowledge_graph" element={<GraphExplorerView />} />
                <Route path="glossary" element={<Navigate to="/ontology_workbench" replace />} />
                <Route path="dict" element={<DictManager />} />
                <Route path="system-config" element={<SystemConfigManager />} />
                {/* 控制面板：平台治理（部署情况/各引擎配置/平台自检，2026-10-14 菜单重构） */}
                <Route path="platform-governance" element={<PlatformGovernance />} />
                {/* K · 知识层 */}
                <Route path="workflow_designer" element={<WorkshopView />} />
                <Route path="project_workbench" element={<ScenarioManagementView />} />
                <Route path="cognitive-workbench" element={<Navigate to="/decision/cognition" replace />} />
                {/* F07-06 工作台三层 IA：我的场景 → 场景详情 → 预测推演 / 经营管控闭环（H-8 P08/P09） */}
                <Route path="workbench" element={<WorkbenchHome />} />
                {/* 2026-11-27：场景引擎配置（算法池/场景模板/认知资产）；旧路径重定向到对应 Tab */}
                <Route path="workbench/scenario-engine" element={<WorkbenchScenarioEngine />} />
                <Route path="workbench/config" element={<Navigate to="/workbench/scenario-engine?tab=algorithms" replace />} />
                <Route path="workbench/templates" element={<Navigate to="/workbench/scenario-engine?tab=templates" replace />} />
                {/* 2026-12-11 新建场景四步向导：必须排在 :scenarioId 之前，否则被参数路由吞掉 */}
                <Route path="workbench/new" element={<WorkbenchScenarioNew />} />
                <Route path="workbench/:scenarioId" element={<WorkbenchScenarioDetail />} />
                {/* 场景工作台简化 v0.3：双 Tab 深链（旧书签零改动，统一落在 ?tab=） */}
                <Route path="workbench/:scenarioId/definition" element={<Navigate to="?tab=definition" replace />} />
                <Route path="workbench/:scenarioId/run" element={<Navigate to="?tab=run" replace />} />
                <Route path="workbench/:scenarioId/forecast" element={<WorkbenchForecast />} />
                <Route path="workbench/:scenarioId/decisions" element={<WorkbenchDecisions />} />
                <Route path="scenario-sandbox/:scenarioId" element={
                    <Suspense fallback={<RouteFallback />}>
                        <SandboxRouteWrapper />
                    </Suspense>
                } />
                <Route path="world_model" element={<WorldModelViewer />} />
                {/* B.0 信息架构归一收口（W196）：单入口 = #/knowledge_view（navConfig
                    tabbable 正主）；#/knowledge 降级为保查询串的重定向。 */}
                <Route path="knowledge" element={<KnowledgeLegacyRedirect />} />
                <Route path="knowledge_view" element={<KnowledgeView />} />
                {/* W · 智能层 */}
                <Route path="agent_studio" element={<Navigate to="/ai-workbench" replace />} />
                <Route path="ai-workbench" element={<AIWorkbench />} />
                <Route path="chatbot_studio" element={<ChatbotStudioRouterPage />} />
                <Route path="workshop" element={<WorkshopView />} />
                <Route path="agent_mesh" element={<AgentMesh />} />
                <Route path="agent-builder/:agentId?" element={<AgentBuilder />} />
                <Route path="agent-test/:agentId" element={<AgentTestConsole />} />
                <Route path="case_library" element={<CaseLibrary />} />
                <Route path="alerts" element={<AlertPanel />} />
                {/* 安全 */}
                <Route path="security-center" element={<SecurityCenter />} />
                <Route path="guardrails" element={<GuardrailsView />} />
                {/* 系统管理 */}
                <Route path="iam" element={<UserManagement />} />
                <Route path="kanban" element={<KanbanBoard />} />
                <Route path="telemetry" element={<TelemetryViewer />} />
                <Route path="tokens" element={<TokenDashboard />} />
                <Route path="tenants" element={<TenantManager />} />
                {/* 引擎监控 */}
                <Route path="engine-security" element={<EngineMonitorRoute engine="security" />} />
                <Route path="engine-data" element={<EngineMonitorRoute engine="data" />} />
                <Route path="engine-ontology" element={<EngineMonitorRoute engine="ontology" />} />
                <Route path="engine-cognitive" element={<CognitiveEngineView />} />
                <Route path="engine-knowledge" element={<EngineMonitorRoute engine="knowledge" />} />
                <Route path="engine-ai" element={<EngineMonitorRoute engine="ai" />} />
                <Route path="engine-tasks" element={<TasksCenterRoute />} />
                {/* 404 fallback — F07-06 工作台兜底页 */}
                <Route path="*" element={<NotFoundWorkbench />} />
              </Route>
            </Routes>
          </Suspense>
          </ToastProvider>
        </ThemeProvider>
    </HashRouter>
  </StrictMode>
  </LanguageProvider>
);
