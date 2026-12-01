/**
 * ECOS Copilot — 智能协处理器抽屉（主壳）
 *
 * <p>本文件只负责**布局与可访问性**；能力实现按职责拆到同目录拆分件：</p>
 * <ul>
 *   <li>`useCopilotSession`  — 智能体选择 / 消息 / slash / 场景路由 / SSE 发送 / 导出 / 重试</li>
 *   <li>`useCopilotChat`     — 七帧承流 + JSON 兜底 + 四类失败 + 停止</li>
 *   <li>`useDrawerResize`    — 可拖宽（相对位移，不读视口）</li>
 *   <li>`useDialogA11y`      — role=dialog / Esc / 焦点陷阱 / 打开聚焦</li>
 *   <li>`CopilotHeader` / `CopilotStepBanner` / `CopilotContextChips` / `CopilotMessageList` / `CopilotInputBar`</li>
 * </ul>
 *
 * <p>方案依据：`docs/30-设计/ECOS-Copilot智能体交互界面优化方案-2026-11-30.md`。
 * **会话边界**：`/agent-loop/chat` 的 SSE 分支不落库 ⇒ 无服务端历史，消息 `persisted` 恒 false。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useRef } from 'react';
import { useLocation } from 'react-router-dom';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';
import { useMediaQuery } from '../../hooks/useMediaQuery';
import CopilotAgentSwitcher from './CopilotAgentSwitcher';
import CopilotSuggestions from './CopilotSuggestions';
import CopilotMessageList from './CopilotMessageList';
import CopilotInputBar from './CopilotInputBar';
import CopilotHeader from './CopilotHeader';
import CopilotStepBanner from './CopilotStepBanner';
import CopilotContextChips from './CopilotContextChips';
import DegradationBanner from '../common/status/DegradationBanner';
import { useCopilotSession } from './useCopilotSession';
import { useDrawerResize } from './useDrawerResize';
import { useDialogA11y } from './useDialogA11y';

interface AIPCopilotDrawerProps {
  isOpen: boolean;
  onClose: () => void;
  viewMode?: 'ontology' | 'explorer' | 'integration' | 'knowledge' | 'aip' | 'security' | 'workshop';
  onViewModeChange?: (mode: 'ontology' | 'explorer' | 'integration' | 'knowledge' | 'aip' | 'security' | 'workshop') => void;
  securityTab?: 'overview' | 'orgs' | 'dac' | 'mac' | 'pbac' | 'row_col' | 'audit';
  onSecurityTabChange?: (tab: 'overview' | 'orgs' | 'dac' | 'mac' | 'pbac' | 'row_col' | 'audit') => void;
}

export default function AIPCopilotDrawer({
  isOpen,
  onClose,
  viewMode = 'aip',
  onViewModeChange = () => {},
  securityTab = 'overview',
  onSecurityTabChange = () => {},
}: AIPCopilotDrawerProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const location = useLocation();
  const isMobile = useMediaQuery('(max-width: 767px)');

  const panelRef = useRef<HTMLDivElement | null>(null);
  const messageListRef = useRef<HTMLDivElement | null>(null);

  /** 拖宽（P0-3）：相对位移推导，不读视口尺寸 */
  const { widthStyle, startResize, resetWidth } = useDrawerResize(isMobile);
  /** 可访问性（P0-1）：Esc 关闭 + 焦点陷阱 + 打开聚焦 */
  useDialogA11y(isOpen, panelRef, onClose);

  const session = useCopilotSession({
    pathname: location.pathname,
    viewMode,
    onViewModeChange,
    onSecurityTabChange,
  });
  const { meta } = session;

  // securityTab 目前仅由自动化流内部消费；保留 prop 形态以兼容既有调用方（API 只增不改）
  void securityTab;

  if (!isOpen) return null;

  return (
    <div
      ref={panelRef}
      role="dialog"
      aria-modal="true"
      aria-labelledby="copilot-drawer-title"
      data-testid="copilot-drawer"
      style={widthStyle}
      className={`fixed inset-y-0 right-0 ${styles.cardBg} shadow-2xl border-l ${styles.cardBorder} flex flex-col z-50 animate-slide-in`}
    >
      {/* 拖宽手柄（桌面；双击复位） */}
      {!isMobile && (
        <div
          role="separator"
          aria-orientation="vertical"
          aria-label={t('copilot.header.resize')}
          onMouseDown={startResize}
          onDoubleClick={resetWidth}
          data-testid="copilot-resize-handle"
          className="absolute left-0 top-0 bottom-0 w-1.5 cursor-col-resize hover:bg-current/10 transition-colors"
        />
      )}

      <CopilotHeader transport={meta.transport} onClose={onClose} />

      <CopilotContextChips pathname={location.pathname} />

      {/* 降级横幅（如实：轮询 ≠ 实时） */}
      {meta.degradedToPoll && (
        <div className="px-3 pt-2 shrink-0" data-testid="copilot-degraded">
          <DegradationBanner active reasons={[t('copilot.step.degradedReason')]} />
        </div>
      )}

      <CopilotStepBanner step={session.currentStep} />

      <CopilotMessageList
        messages={session.messages}
        isTyping={session.isTyping && !meta.running}
        scrollRef={messageListRef}
        liveText={meta.running ? meta.liveContent : undefined}
        liveStepCount={meta.running ? meta.liveSteps.length : 0}
        onRetry={session.retryFailedTurn}
      />

      <CopilotSuggestions
        open={session.suggestOpen}
        title={t('copilot.chat.quickHeader')}
        hint={session.suggestionHint}
        items={session.suggestions}
        emptyText={t('copilot.suggestions.empty')}
        disabled={session.busy}
        onToggle={() => session.setSuggestOpen((v: boolean) => !v)}
        onAsk={(text) => { void session.sendQuery(text); }}
      />

      <CopilotInputBar
        value={session.inputText}
        onChange={session.setInputText}
        onSubmit={session.handleSendMessage}
        disabled={session.isTyping || !!session.currentStep}
        running={meta.running}
        onStop={session.stop}
        agentSlot={(
          <CopilotAgentSwitcher
            agents={session.agents}
            selectedId={session.selectedAgentId}
            onSelect={session.handleAgentSelect}
            disabled={session.busy}
          />
        )}
      />
    </div>
  );
}
