/**
 * Copilot 会话编排 hook（P1/P2 拆分件）。
 *
 * <p>把「智能体选择 / 消息队列 / slash 指令 / 场景路由 / SSE 发送 / 导出 / 重试 / 建议」
 * 从抽屉主壳中抽出，主壳只保留布局与可访问性。行为与拆分前逐字一致，
 * 仅搬移归属，不改变语义（尤其：slash 未识别时如实提示、场景命中走真实自动化流）。</p>
 *
 * <p><b>边界（禁夸大）</b>：`/agent-loop/chat` 的 SSE 分支不落库 ⇒ 消息 `persisted` 恒 false，
 * 导出仅含内存消息，不得声称服务端可回查。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLanguage } from '../LanguageContext';
import { useAipAutomation } from './useAipAutomation';
import { useCopilotChat } from './useCopilotChat';
import { AgentScenarioType, scenarioPrompt } from './AgentScenarioData';
import { parseSlashCommand } from './slashCommands';
import { fetchCopilotAgents, type CopilotAgentInfo } from '../../services/copilotApi';
import type { CopilotMessage } from './copilotTypes';

type ViewMode = 'ontology' | 'explorer' | 'integration' | 'knowledge' | 'aip' | 'security' | 'workshop';
type SecurityTab = 'overview' | 'orgs' | 'dac' | 'mac' | 'pbac' | 'row_col' | 'audit';

/**
 * 从自由文本识别 4 条真实安全场景（纯逻辑关键字，非展示文案）。
 * 未命中一律走真实 chat，不进入自动化。
 */
function detectScenarioType(viewMode: ViewMode | undefined, query: string): AgentScenarioType | null {
  if (viewMode === 'security' || query.includes('安全') || query.includes('隔离') || query.includes('信任') || query.includes('审计') || query.includes('GDPR') || query.includes('脱敏') || query.includes('掩膜') || query.includes('行列') || query.includes('财务') || query.includes('越权') || query.includes('日志')) {
    if (query.includes('GDPR') || query.includes('零信任') || query.includes('欧盟')) return 'sec_gdpr';
    if (query.includes('脱敏') || query.includes('行列') || query.includes('ssn') || query.includes('过滤') || query.includes('pilots')) return 'sec_row_col';
    if (query.includes('审计') || query.includes('日志') || query.includes('拦截') || query.includes('扫描') || query.includes('越权')) return 'sec_audit';
    return 'sec_finance';
  }
  return null;
}

/** 是否命中 4 条真实安全场景的预设提问（逻辑字符串比对，非展示）。 */
function isScenarioQuery(t: (k: string) => string, query: string): boolean {
  if (query.startsWith('/')) return true;
  const typeList: AgentScenarioType[] = ['sec_gdpr', 'sec_row_col', 'sec_finance', 'sec_audit'];
  return typeList.some((type) => query.includes(scenarioPrompt(t, type).slice(0, 15)));
}

/** 当前路由 → 默认智能体（前缀最长匹配；无命中回 AI 智能体）。 */
function resolveAgentForRoute(agents: CopilotAgentInfo[], pathname: string): CopilotAgentInfo | undefined {
  let best: CopilotAgentInfo | undefined;
  let bestLen = -1;
  for (const agent of agents) {
    for (const route of agent.routes ?? []) {
      if (pathname === route || pathname.startsWith(route + '/')) {
        if (route.length > bestLen) {
          best = agent;
          bestLen = route.length;
        }
      }
    }
  }
  return best ?? agents.find((a) => a.id === 'agent-ai') ?? agents[0];
}

export interface CopilotSessionOptions {
  pathname: string;
  viewMode?: ViewMode;
  onViewModeChange: (mode: 'security') => void;
  onSecurityTabChange: (tab: SecurityTab) => void;
}

export function useCopilotSession({ pathname, viewMode, onViewModeChange, onSecurityTabChange }: CopilotSessionOptions) {
  const { t } = useLanguage();
  const [inputText, setInputText] = useState('');
  const [agents, setAgents] = useState<CopilotAgentInfo[]>([]);
  const [manualAgentId, setManualAgentId] = useState<string | null>(null);
  const [suggestOpen, setSuggestOpen] = useState(false);
  const sessionIdRef = useRef(`copilot-${Date.now()}`);

  const {
    messages: automationMessages,
    isTyping,
    currentStep,
    setMessages: setAutomationMessages,
    runAgentAutomation,
  } = useAipAutomation({
    onViewModeChange: onViewModeChange as never,
    onSecurityTabChange: onSecurityTabChange as never,
    showToast: () => {},
  });

  // 6 内置智能体目录（服务端单源）；不可用时保持空列表（不伪造智能体）
  useEffect(() => {
    let cancelled = false;
    fetchCopilotAgents()
      .then((list) => { if (!cancelled) setAgents(list); })
      .catch(() => { if (!cancelled) setAgents([]); });
    return () => { cancelled = true; };
  }, []);

  const now = useCallback(() => new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }), []);
  const makeId = useCallback((prefix: string) => `${prefix}-${Date.now()}`, []);
  const { ask, stop, reset: resetStream, meta } = useCopilotChat({ makeId, now });

  const resetConversation = useCallback(() => {
    setAutomationMessages((prev) => prev.filter((m) => m.id === 'welcome'));
    sessionIdRef.current = `copilot-${Date.now()}`;
    setInputText('');
    setSuggestOpen(false);
    resetStream();
  }, [setAutomationMessages, resetStream]);

  // 路由变化 → 回到该页面的默认智能体（清掉手动覆盖）
  useEffect(() => { setManualAgentId(null); }, [pathname]);

  const routeAgent = useMemo(() => resolveAgentForRoute(agents, pathname), [agents, pathname]);
  const selectedAgentId = manualAgentId && agents.some((a) => a.id === manualAgentId)
    ? manualAgentId
    : (routeAgent?.id ?? 'agent-ai');
  const selectedAgent = agents.find((a) => a.id === selectedAgentId);

  // 生效智能体变化 → 清空对话（2026-11-25 用户要求：切换智能体时清空对话框内容）
  const prevAgentIdRef = useRef(selectedAgentId);
  useEffect(() => {
    if (prevAgentIdRef.current === selectedAgentId) return;
    prevAgentIdRef.current = selectedAgentId;
    resetConversation();
  }, [selectedAgentId, resetConversation]);

  /** 消息区单一数据源：自动化消息与流式消息共用同一类型 */
  const messages = automationMessages as CopilotMessage[];

  const suggestions = useMemo(() => {
    const defaults = selectedAgent?.quickQuestions ?? [];
    const recentTopics = messages
      .filter((m) => m.sender === 'user')
      .slice(-3)
      .map((m) => m.text.replace(/\s+/g, ' ').trim())
      .filter(Boolean)
      .map((text) => (text.length > 28 ? `${text.slice(0, 28)}…` : text))
      .map((topic) => t('copilot.suggestions.followUp', { topic }));
    return Array.from(new Set([...recentTopics, ...defaults])).slice(0, 4);
  }, [selectedAgent, messages, t]);

  const suggestionHint = useMemo(() => {
    const userCount = messages.filter((m) => m.sender === 'user').length;
    if (userCount > 0) return t('copilot.suggestions.hintUser', { count: userCount });
    return t('copilot.suggestions.hintAgent', { name: selectedAgent?.name ?? t('copilot.header.title') });
  }, [messages, selectedAgent, t]);

  const busy = isTyping || !!currentStep || meta.running;

  const appendMessage = useCallback((msg: CopilotMessage) => {
    setAutomationMessages((prev) => [...prev, msg]);
  }, [setAutomationMessages]);

  /** 导出本会话（仅内存消息；SSE 通道不落库，页脚如实标注）。 */
  const exportConversation = useCallback(() => {
    const header = [
      `# ${t('copilot.header.title')}`,
      `导出时间: ${new Date().toLocaleString()}`,
      `智能体: ${selectedAgent?.name ?? selectedAgentId}`,
      '> 本导出仅含当前页面内存中的对话；当前传输通道不落库，服务端无可回查的历史。',
      '',
    ];
    const body = messages.flatMap((m) => [
      `### ${m.sender === 'user' ? t('copilot.chat.user') : t('copilot.chat.agent')} — ${m.timestamp}`,
      '',
      m.text,
      '',
    ]);
    const blob = new Blob([[...header, ...body].join('\n')], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `copilot-${Date.now()}.md`;
    a.click();
    URL.revokeObjectURL(url);
  }, [t, selectedAgent, selectedAgentId, messages]);

  /** 上下文注入（P2-2）：后端 `buildConfig` 真实读取 `systemPrompt`。 */
  const contextPrompt = useMemo(
    () => `${t('copilot.ctx.title')}: ${t('copilot.ctx.route')} = ${pathname}`,
    [t, pathname],
  );

  /** 统一发送：先解析本地 slash 指令；命中场景 → 自动化流；否则 → agent-loop 真实对话。 */
  const sendQuery = useCallback(async (raw: string) => {
    const query = raw.trim();
    if (!query || busy) return;

    const slash = parseSlashCommand(query);
    if (slash) {
      if (slash.kind === 'new') { resetConversation(); return; }
      if (slash.kind === 'agent') {
        if (agents.some((a) => a.id === slash.agentId)) {
          setManualAgentId(slash.agentId);
        } else {
          appendMessage({ id: `sys-${Date.now()}`, sender: 'agent', text: t('copilot.slash.unknown', { cmd: query }), timestamp: now(), status: 'done' });
        }
        return;
      }
      if (slash.kind === 'export') { exportConversation(); return; }
      appendMessage({ id: `sys-${Date.now()}`, sender: 'agent', text: t('copilot.slash.unknown', { cmd: query }), timestamp: now(), status: 'done' });
      return;
    }

    const scenario = isScenarioQuery(t, query) ? detectScenarioType(viewMode, query) : null;
    if (scenario) {
      await runAgentAutomation(scenario, query);
      return;
    }

    appendMessage({ id: `user-${Date.now()}`, sender: 'user', text: query, timestamp: now(), status: 'done' });
    const reply = await ask({
      agentId: selectedAgentId,
      message: query,
      sessionId: sessionIdRef.current,
      systemPrompt: contextPrompt,
    });
    appendMessage(reply);
  }, [busy, t, viewMode, selectedAgentId, runAgentAutomation, appendMessage, ask, now, agents, resetConversation, exportConversation, contextPrompt]);

  /** 输入框提交：清空输入再发送。 */
  const handleSendMessage = useCallback(async (e: React.FormEvent) => {
    e.preventDefault();
    const query = inputText.trim();
    if (!query) return;
    setInputText('');
    await sendQuery(query);
  }, [inputText, sendQuery]);

  /** 重试失败轮次：本地重发同一条问题（不是「重新生成」——后端无该端点）。 */
  const retryFailedTurn = useCallback((failed: CopilotMessage) => {
    const idx = messages.findIndex((m) => m.id === failed.id);
    const prevUser = idx > 0 ? messages.slice(0, idx).reverse().find((m) => m.sender === 'user') : undefined;
    if (!prevUser) return;
    setAutomationMessages((prev) => prev.filter((m) => m.id !== failed.id));
    appendMessage({ id: `user-${Date.now()}`, sender: 'user', text: prevUser.text, timestamp: now(), status: 'done' });
    void ask({ agentId: selectedAgentId, message: prevUser.text, sessionId: sessionIdRef.current, systemPrompt: contextPrompt })
      .then(appendMessage);
  }, [messages, setAutomationMessages, appendMessage, now, ask, selectedAgentId, contextPrompt]);

  return {
    // 状态
    inputText, setInputText,
    agents, selectedAgentId, selectedAgent,
    suggestOpen, setSuggestOpen,
    messages, suggestions, suggestionHint, busy, isTyping, currentStep,
    meta,
    // 动作
    handleAgentSelect: setManualAgentId,
    handleSendMessage,
    sendQuery,
    stop,
    retryFailedTurn,
    resetConversation,
  };
}
