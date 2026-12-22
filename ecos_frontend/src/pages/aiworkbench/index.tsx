/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useState, useEffect, useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';
import { AIPLogicPipeline, AIPAgent, AIPModel, AIPGuardrail, AIPAuditLog } from '../../types/aiworkbench';
import {
  fetchAIPAgentsFromMesh,
  fetchGuardrailPolicies,
  fetchPipelineDefinitions,
  fetchAgentModels,
  fetchAIPAuditLogs,
} from './api';
import DashboardView from './DashboardView';
import LogicView from './LogicView';
import ModelCatalogView from './ModelCatalogView';
import AgentPlayground from './AgentPlayground';
import EvalsView from './EvalsView';
import ChatbotStudioView from './ChatbotStudioView';
import {
  LayoutDashboard, FlaskConical, Cpu, BarChart3, Layers,
  CloudOff, RefreshCw, MessageSquare, AlertTriangle,
} from 'lucide-react';
import { useTheme } from '../../components/ThemeContext';
import { useLanguage } from '../../components/LanguageContext';

type TabId = 'overview' | 'chatbotStudio' | 'playground' | 'orchestration' | 'evals' | 'models';

/**
 * 左侧/移动端菜单项（2026-11-23 用户裁决：去掉「智能体编排」菜单，保留「逻辑编排」）。
 * 2026-11-30 用户裁决：智能体由独立路由 /chatbot_studio 改回**页内 Tab**——原实现点击
 * 「智能体」会整页替换掉 AI 工作台自己的左侧菜单（与知识/本体/数据工作台的页内切换
 * 形态不一致），且会在全局标签条留下一个无法解析的「未知页面」标签。旧 URL
 * /chatbot_studio 保留为 `?tab=chatbotStudio` 的兼容重定向（main.tsx）。
 */
const NAV_TABS: Array<{
  id: TabId;
  icon: React.ComponentType<{ size?: number | string; className?: string }>;
  labelKey: string;
  descKey: string;
}> = [
  { id: 'overview', icon: LayoutDashboard, labelKey: 'aiworkbench.tab.overview', descKey: 'aiworkbench.tabdesc.overview' },
  { id: 'chatbotStudio', icon: MessageSquare, labelKey: 'aiworkbench.tab.chatbotStudio', descKey: 'aiworkbench.tabdesc.chatbotStudio' },
  { id: 'orchestration', icon: Cpu, labelKey: 'aiworkbench.tab.orchestration', descKey: 'aiworkbench.tabdesc.orchestration' },
  { id: 'playground', icon: FlaskConical, labelKey: 'aiworkbench.tab.playground', descKey: 'aiworkbench.tabdesc.playground' },
  { id: 'evals', icon: BarChart3, labelKey: 'aiworkbench.tab.evals', descKey: 'aiworkbench.tabdesc.evals' },
  { id: 'models', icon: Layers, labelKey: 'aiworkbench.tab.models', descKey: 'aiworkbench.tabdesc.models' },
];

const VIEW_TITLES: Record<TabId, string> = {
  overview: 'aiworkbench.viewTitle.overview',
  chatbotStudio: 'aiworkbench.viewTitle.chatbotStudio',
  playground: 'aiworkbench.viewTitle.playground',
  orchestration: 'aiworkbench.viewTitle.orchestration',
  evals: 'aiworkbench.viewTitle.evals',
  models: 'aiworkbench.viewTitle.models',
};

/** 可接受的 `?tab=` 深链取值（与 NAV_TABS 同源，模块级常量避免每次渲染重建）。 */
const TAB_IDS: readonly TabId[] = ['overview', 'chatbotStudio', 'playground', 'orchestration', 'evals', 'models'];

/** 解析 `?tab=` → TabId（未知值/缺省落 overview）。 */
function parseTab(raw: string | null): TabId {
  return raw && (TAB_IDS as readonly string[]).includes(raw) ? (raw as TabId) : 'overview';
}

interface AIPWorkbenchProps {
  showToast?: (type: 'success' | 'info' | 'error', msg: string) => void;
}

export default function AIPWorkbench({ showToast }: AIPWorkbenchProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [searchParams, setSearchParams] = useSearchParams();
  // 页内 Tab 深链：#/ai-workbench?tab=<TabId>（2026-11-23 起不再接受 wagent_studio 别名；
  // 2026-11-30 起 chatbotStudio 回归页内 Tab，旧 /chatbot_studio 由此重定向承接）
  const [currentTab, setCurrentTab] = useState<TabId>(() => parseTab(searchParams.get('tab')));

  // 地址栏 ?tab= 与页内状态双向同步：外部深链进入（含 /chatbot_studio 重定向）时跟随 URL，
  // 页内点击时回写 replace 型查询串（不新增历史栈）。
  useEffect(() => {
    const next = parseTab(searchParams.get('tab'));
    setCurrentTab((prev) => (prev === next ? prev : next));
  }, [searchParams]);

  const selectTab = useCallback((id: TabId) => {
    setCurrentTab(id);
    const next = new URLSearchParams(searchParams);
    if (id === 'overview') next.delete('tab');
    else next.set('tab', id);
    setSearchParams(next, { replace: true });
  }, [searchParams, setSearchParams]);

  // Master AIP States (loaded from backend API, PMO-43 T3: errors are
  // re-thrown rather than swallowed — the affected tab shows an inline
  // error + retry state instead of silently rendering empty data).
  const [pipelines, setPipelines] = useState<AIPLogicPipeline[]>([]);
  const [agents, setAgents] = useState<AIPAgent[]>([]);
  const [models, setModels] = useState<AIPModel[]>([]);
  const [guardrails, setGuardrails] = useState<AIPGuardrail[]>([]);
  // §4.5：审计流禁 mock 播种 —— 空态起步，GET /api/v1/aip/audit-logs 真实加载
  const [auditLogs, setAuditLogs] = useState<AIPAuditLog[]>([]);
  const [auditError, setAuditError] = useState<string | undefined>(undefined);
  type LoadKey = 'pipelines' | 'agents' | 'models' | 'guardrails';
  const [loadErrors, setLoadErrors] = useState<Partial<Record<LoadKey, string>>>({});

  const loadPipelines = useCallback(() => {
    setLoadErrors((prev) => ({ ...prev, pipelines: undefined }));
    fetchPipelineDefinitions()
      .then(setPipelines)
      .catch((e) => setLoadErrors((prev) => ({ ...prev, pipelines: e?.message || String(e) })));
  }, []);
  const loadAgents = useCallback(() => {
    setLoadErrors((prev) => ({ ...prev, agents: undefined }));
    fetchAIPAgentsFromMesh()
      .then(setAgents)
      .catch((e) => setLoadErrors((prev) => ({ ...prev, agents: e?.message || String(e) })));
  }, []);
  const loadModels = useCallback(() => {
    setLoadErrors((prev) => ({ ...prev, models: undefined }));
    fetchAgentModels()
      .then(setModels)
      .catch((e) => setLoadErrors((prev) => ({ ...prev, models: e?.message || String(e) })));
  }, []);
  const loadGuardrails = useCallback(() => {
    setLoadErrors((prev) => ({ ...prev, guardrails: undefined }));
    fetchGuardrailPolicies()
      .then(setGuardrails)
      .catch((e) => setLoadErrors((prev) => ({ ...prev, guardrails: e?.message || String(e) })));
  }, []);
  const loadAuditLogs = useCallback(() => {
    setAuditError(undefined);
    fetchAIPAuditLogs()
      .then(setAuditLogs)
      .catch((e) => setAuditError(e?.message || String(e)));
  }, []);

  // Load data from backend APIs on mount
  useEffect(() => {
    loadAgents();
    loadGuardrails();
    loadPipelines();
    loadModels();
    loadAuditLogs();
  }, [loadAgents, loadGuardrails, loadPipelines, loadModels, loadAuditLogs]);

  // DashboardView 的导航按钮落地到真实入口（护栏绑定矩阵在 Models 子 Tab；
  // 智能体管理为页内 chatbotStudio Tab —— 2026-11-30 起不再整页跳独立路由）
  const handleNavigateToView = useCallback((view: 'logic' | 'agent' | 'model' | 'guardrails') => {
    if (view === 'logic') selectTab('orchestration');
    else if (view === 'model' || view === 'guardrails') selectTab('models');
    else selectTab('chatbotStudio');
  }, [selectTab]);

  // 智能体 Tab 的取证回执：会话内累积并在 Tab 顶部如实标注「本地会话审计 ≠ 服务端审计流」
  // （服务端审计流由本页 loadAuditLogs 的 GET /api/v1/aip/audit-logs 承载，两者不混用）
  const [sessionAudit, setSessionAudit] = useState<AIPAuditLog[]>([]);
  const handleAddAuditLog = useCallback((log: AIPAuditLog) => {
    setSessionAudit((prev) => [...prev, { ...log, localOrigin: true }]);
  }, []);

  const hasLoadError = Boolean(loadErrors.pipelines || loadErrors.agents || loadErrors.models || loadErrors.guardrails || auditError);

  // 单一内容树：桌面/移动共用一次挂载（原双分支各挂一份会双实例化视图）
  const content = (
    <>
      {currentTab === 'overview' && (
        <DashboardView
          pipelines={pipelines}
          agents={agents}
          models={models}
          auditLogs={auditLogs}
          auditError={auditError}
          onRetryAudit={loadAuditLogs}
          onNavigateToView={handleNavigateToView}
        />
      )}
      {currentTab === 'chatbotStudio' && (
        <div className="h-full w-full flex flex-col min-h-0">
          {sessionAudit.length > 0 && (
            <div className={`px-3 py-1 text-[9px] ${styles.cardTextMuted} border-b ${styles.cardBorder} shrink-0`}>
              {t('aiworkbench.chatbot.sessionAuditLocalNote').replace('{count}', String(sessionAudit.length))}
            </div>
          )}
          {/* 智能体加载失败须与"空列表"区分：此前只渲染"无匹配智能体"，服务未启动时也无从判断 */}
          {loadErrors.agents && (
            <div role="alert"
              className={`px-3 py-2 text-[10px] border-b ${styles.cardBorder} ${styles.dangerText ?? styles.cardText} flex items-center gap-2 shrink-0`}>
              <AlertTriangle size={12} className="shrink-0" />
              <span className="flex-1 truncate">
                {t('aiworkbench.chatbot.agentsLoadFailed').replace('{message}', loadErrors.agents)}
              </span>
              <button type="button" onClick={loadAgents}
                className={`px-2 py-0.5 rounded border ${styles.cardBorder} font-bold cursor-pointer`}>
                {t('common.retry')}
              </button>
            </div>
          )}
          <div className="flex-1 min-h-0">
            <ChatbotStudioView
              agents={agents}
              models={models}
              guardrails={guardrails}
              onUpdateAgents={setAgents}
              onUpdateGuardrails={setGuardrails}
              onAddAuditLog={handleAddAuditLog}
              showToast={showToast}
            />
          </div>
        </div>
      )}
      {currentTab === 'playground' && (
        <AgentPlayground agents={agents} models={models} showToast={showToast} />
      )}
      {currentTab === 'orchestration' && (loadErrors.pipelines
        ? <ErrorState message={loadErrors.pipelines} onRetry={loadPipelines} />
        : <LogicView
            pipelines={pipelines}
            models={models}
            onUpdatePipelines={setPipelines}
            showToast={showToast}
          />
      )}
      {currentTab === 'evals' && (
        <EvalsView agents={agents} models={models} />
      )}
      {currentTab === 'models' && (loadErrors.models
        ? <ErrorState message={loadErrors.models} onRetry={loadModels} />
        : <ModelCatalogView
            models={models}
            agents={agents}
            guardrails={guardrails}
            onUpdateModels={setModels}
            onReloadModels={loadModels}
            showToast={showToast}
          />
      )}
    </>
  );

  return (
    <div className={`h-full w-full flex flex-col md:flex-row overflow-hidden ${styles.appBg} ${styles.appText} font-sans`}>
      {/* Mobile: brand header + horizontal scroll tab bar (below md) */}
      <div className="md:hidden w-full flex flex-col shrink-0">
        <div className={`flex items-center gap-2 px-3 pt-2 pb-1 shrink-0 ${styles.cardBg}`}>
          <span className={`p-1 rounded ${styles.accentBg} ${styles.accentText} flex items-center justify-center`}>
            <LayoutDashboard size={13} className="animate-pulse" />
          </span>
          <span className={`font-extrabold text-[11px] leading-tight tracking-wide ${styles.cardText}`}>
            {t('aiworkbench.brand')}
          </span>
          <span className={`text-[9px] px-1 py-0.5 rounded font-mono shrink-0 ${styles.badgeBg} ${styles.muted}`}>
            {t('aiworkbench.footer.envBadge')}
          </span>
        </div>

        {/* Horizontal scroll tab bar — flat, all 6 entries in a single row */}
        <div className={`flex-shrink-0 border-b overflow-x-auto whitespace-nowrap -mx-1 px-1 ${styles.cardBg} ${styles.cardBorder}`}>
          <div className="flex flex-nowrap gap-0.5 items-end pt-2">
            {NAV_TABS.map((tab) => {
              const isActive = currentTab === tab.id;
              const IconComp = tab.icon;
              return (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => selectTab(tab.id)}
                  className={`h-9 px-3 rounded-t-md border-t-2 flex items-center gap-2 text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer transition ${
                    isActive
                      ? `bg-transparent ${styles.accentText} font-bold ${styles.accentBorder}`
                      : `border-transparent opacity-70 hover:opacity-100 ${styles.cardTextMuted}`
                  }`}
                >
                  <IconComp size={13} className="shrink-0" />
                  {t(tab.labelKey)}
                </button>
              );
            })}
          </div>
        </div>
      </div>

      {/* Desktop: left sidebar (md+) */}
      <div className={`hidden md:flex w-64 flex-shrink-0 border-r flex-col h-full text-xs ${styles.sidebarBg} ${styles.sidebarBorder}`}>
        {/* Title / Branding */}
        <div className={`p-3 border-b ${styles.sidebarBorder}`}>
          <div className={`py-2 px-3 ${styles.cardBg} ${styles.sidebarText} rounded-lg flex items-center justify-between shadow-xs`}>
            <div className="flex items-center gap-2 truncate">
              <span className={`p-1 rounded ${styles.accentBg} ${styles.accentText} flex items-center justify-center`}>
                <LayoutDashboard size={13} className="animate-pulse" />
              </span>
              <div className="flex flex-col min-w-0">
                <span className={`font-extrabold text-[11px] leading-tight tracking-wide ${styles.sidebarText}`}>
                  {t('aiworkbench.brand')}
                </span>
                <span className={`text-[9px] font-medium leading-none mt-0.5 ${styles.muted}`}>
                  {t('aiworkbench.brandTagline')}
                </span>
              </div>
            </div>
            <span className={`text-[9px] px-1 py-0.5 rounded font-mono shrink-0 ${styles.badgeBg} ${styles.muted}`}>
              {t('aiworkbench.footer.envBadge')}
            </span>
          </div>
        </div>

        {/* Sidebar Nav Items */}
        <div className="flex-1 overflow-y-auto p-3 space-y-1">
          {NAV_TABS.map((tab) => {
            const isActive = currentTab === tab.id;
            const IconComp = tab.icon;
            return (
              <button
                key={tab.id}
                type="button"
                onClick={() => selectTab(tab.id)}
                className={`w-full p-2.5 rounded-lg text-left transition-all cursor-pointer flex items-start gap-3 border ${
                  isActive
                    ? `${styles.sidebarActiveBg} ${styles.sidebarActiveText}`
                    : `${styles.sidebarText} ${styles.sidebarHoverBg} border-transparent`
                }`}
              >
                <span className={`p-1.5 rounded-md flex items-center justify-center shrink-0 transition-all ${
                  isActive ? `${styles.accentBg} ${styles.accentText}` : `${styles.badgeBg} ${styles.muted}`
                }`}>
                  <IconComp size={13} />
                </span>
                <div className="flex flex-col min-w-0">
                  <span className={`text-[11px] font-bold leading-normal ${isActive ? styles.sidebarActiveText : styles.sidebarText}`}>
                    {t(tab.labelKey)}
                  </span>
                  <span className={`text-[9px] truncate mt-0.5 font-medium leading-none ${styles.muted}`}>
                    {t(tab.descKey)}
                  </span>
                </div>
              </button>
            );
          })}
        </div>

        {/* Sidebar Footer — 在线/降级徽章按真实加载结果判定，禁恒亮 */}
        <div className={`p-3 border-t ${styles.sidebarBorder} shrink-0`}>
          <div className={`p-2.5 ${styles.cardBg} border ${styles.sidebarBorder} rounded-lg space-y-1.5 shadow-2xs`}>
            <div className={`flex items-center justify-between text-[10px] font-bold ${styles.muted}`}>
              <span className="flex items-center gap-1.5">
                <span className={`h-1.5 w-1.5 rounded-full animate-ping ${hasLoadError ? styles.dangerText : styles.successText} bg-current`} />
                <span>{hasLoadError ? t('aiworkbench.footer.degradedTitle') : t('aiworkbench.footer.onlineTitle')}</span>
              </span>
              <span className={`text-[9px] px-1.5 py-0.5 rounded font-mono ${hasLoadError ? `${styles.dangerBg} ${styles.dangerText}` : `${styles.successBg} ${styles.successText}`}`}>
                {hasLoadError ? t('aiworkbench.footer.degradedBadge') : t('aiworkbench.footer.onlineBadge')}
              </span>
            </div>
            <div className={`w-full ${styles.cardBorder} rounded-full h-1`}>
              <div className={`h-1 rounded-full w-4/5 animate-pulse ${hasLoadError ? styles.dangerBg : styles.successBg}`} />
            </div>
            <p className={`text-[9px] leading-tight ${styles.muted}`}>
              {t('aiworkbench.footer.shieldText')}
            </p>
          </div>
        </div>
      </div>

      {/* Content area — mounted exactly once */}
      <div className={`flex-1 overflow-hidden relative flex flex-col w-full min-w-0 ${styles.appBg}`}>
        {/* Right Stage Sub-Header for View Title (desktop only) */}
        <div className={`h-10 ${styles.cardBg} border-b ${styles.cardBorder} px-6 hidden md:items-center md:justify-between shrink-0`}>
          <div className="flex items-center gap-2">
            <span className={`font-extrabold text-xs ${styles.cardText}`}>
              {t(VIEW_TITLES[currentTab])}
            </span>
            <span className={`text-[10px] px-1.5 py-0.5 rounded font-mono font-medium ${styles.badgeBg} ${styles.muted}`}>
              {t('aiworkbench.footer.moduleCode')}
            </span>
          </div>
          <div className="flex items-center gap-1">
            <span className={`h-2 w-2 rounded-full animate-pulse bg-current ${hasLoadError ? styles.dangerText : styles.infoText}`} />
            <span className={`text-[10px] font-medium ${styles.muted}`}>
              {t('aiworkbench.footer.boundary')}
            </span>
          </div>
        </div>

        <div className="flex-1 overflow-hidden relative">
          {content}
        </div>
      </div>
    </div>
  );
}

/**
 * PMO-43 T3: inline error/retry state for the AIP data-fetch
 * anti-patterns ("terminal coding style: empty catch → real error state,
 * error/retry to the UI"). Pure presentation — no global state store.
 * Kept verbatim from the original spec (already theme-token aware).
 */
const ErrorState: React.FC<{ message?: string; onRetry: () => void }> = ({ message, onRetry }) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <div
      className={`h-full w-full flex flex-col items-center justify-center gap-3 text-sm ${styles.appText} px-6`}
      role="alert"
    >
      <CloudOff size={36} className="opacity-60 shrink-0" />
      <div className="text-center leading-relaxed">
        <p className="font-semibold">{t('network.error.title')}</p>
        <p className="opacity-70 text-xs mt-1 max-w-md">{message}</p>
      </div>
      <button
        type="button"
        onClick={onRetry}
        className={`flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-semibold border ${styles.cardBorder} bg-transparent shadow-xs hover:opacity-80 cursor-pointer`}
      >
        <RefreshCw size={13} />
        {t('network.retry')}
      </button>
    </div>
  );
};
