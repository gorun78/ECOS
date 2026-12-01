/**
 * AIP Copilot — 消息列表（P0/P1 改造）
 *
 * <p>2026-11-30 改造要点：</p>
 * <ol>
 *   <li><b>自动滚动</b>：距底 ≤80px 时跟随到底；用户上滑查看历史即暂停跟随（不强制拽回）。</li>
 *   <li><b>工具步骤独立渲染</b>：`steps` 渲染为可折叠的工具 chip 列表，不再把
 *       「> 已调用工具: xxx」拼进正文（旧实现会把 `>` 与反引号原样漏出）。</li>
 *   <li><b>traceId 常显</b>：成功态也显示等宽 chip 并可复制，便于追问时贴给后端排障。</li>
 *   <li><b>复制</b>：agent 气泡可一键复制正文。</li>
 *   <li><b>流式气泡</b>：`liveText` 非空时渲染带光标的流式气泡（数据来自 SSE delta 累计）。</li>
 *   <li><b>降级角标</b>：`degraded` 气泡标注「非实时」，禁把轮询结果冒充流式。</li>
 * </ol>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Bot, Check, Copy, User, Wrench } from 'lucide-react';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';
import { TOKEN_UNKNOWN } from '../../services/sseFrames';
import ErrorPanel from '../common/status/ErrorPanel';
import type { CopilotMessage } from './copilotTypes';

interface CopilotMessageListProps {
  messages: CopilotMessage[];
  isTyping: boolean;
  /** 外部可传（兼容旧调用）；不传则内部自持 */
  scrollRef?: React.MutableRefObject<HTMLDivElement | null>;
  /** SSE 增量累计正文（流式中） */
  liveText?: string;
  /** 流式中的步骤数（用于显示「已调用 N 个工具」） */
  liveStepCount?: number;
  /** 重试回调（本地重发同一问题，非「重新生成」） */
  onRetry?: (msg: CopilotMessage) => void;
}

/** 跟随阈值：距底超过该像素即视为「用户在看历史」，暂停自动滚动。 */
const FOLLOW_THRESHOLD_PX = 80;

/**
 * 解析一行内的 `**bold**` 与 `` `code` ``。
 * 刻意不引入 markdown 依赖：Copilot 的正文由后端模板控制，只有强调与等宽两种内联标记。
 */
function parseInline(line: string, keyPrefix: string, boldClass: string, codeClass: string): React.ReactNode[] {
  const nodes: React.ReactNode[] = [];
  const regex = /(\*\*(.+?)\*\*|`([^`]+)`)/g;
  let last = 0;
  let m = regex.exec(line);
  let i = 0;
  while (m !== null) {
    if (m.index > last) nodes.push(line.substring(last, m.index));
    if (m[2] !== undefined) {
      nodes.push(<strong key={`${keyPrefix}-b${i}`} className={boldClass}>{m[2]}</strong>);
    } else {
      nodes.push(
        <code key={`${keyPrefix}-c${i}`} className={`px-1 py-0.5 rounded font-mono text-[10px] ${codeClass}`}>
          {m[3]}
        </code>,
      );
    }
    last = regex.lastIndex;
    m = regex.exec(line);
    i += 1;
  }
  if (last < line.length) nodes.push(line.substring(last));
  return nodes.length > 0 ? nodes : [line];
}

/** 格式化分项用量：-1 表示后端未上报（禁显示 0）。 */
function formatTokens(value: number | undefined, unreported: string): string {
  if (value === undefined || value === null || value === TOKEN_UNKNOWN) return unreported;
  return String(value);
}

export default function CopilotMessageList({
  messages,
  isTyping,
  scrollRef,
  liveText,
  liveStepCount = 0,
  onRetry,
}: CopilotMessageListProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const agentLabel = t('copilot.chat.agent');
  const userLabel = t('copilot.chat.user');
  const executing = t('copilot.chat.executingAction');
  const unreported = t('copilot.usage.unreported');

  const innerRef = useRef<HTMLDivElement | null>(null);
  const containerRef = scrollRef ?? innerRef;
  const followRef = useRef(true);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const onScroll = useCallback(() => {
    const el = containerRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    followRef.current = distance <= FOLLOW_THRESHOLD_PX;
  }, [containerRef]);

  // 新消息/流式增量到达：仅在「跟随中」时滚到底
  useLayoutEffect(() => {
    const el = containerRef.current;
    if (!el || !followRef.current) return;
    el.scrollTop = el.scrollHeight;
  }, [containerRef, messages, liveText, isTyping]);

  useEffect(() => {
    if (copiedId === null) return;
    const timer = window.setTimeout(() => setCopiedId(null), 1800);
    return () => window.clearTimeout(timer);
  }, [copiedId]);

  const handleCopy = useCallback(async (id: string, text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedId(id);
    } catch {
      // 剪贴板不可用（非 https / 权限拒绝）时不静默谎报成功
      setCopiedId(null);
    }
  }, []);

  const renderSteps = (msg: CopilotMessage) => {
    if (!msg.steps || msg.steps.length === 0) return null;
    const toolSteps = msg.steps.filter((s) => s.tool !== '-' && s.tool !== '');
    if (toolSteps.length === 0) return null;
    const names = Array.from(new Set(toolSteps.map((s) => s.tool)));
    return (
      <details className={`mt-2 pt-2 border-t ${styles.appBorder}`}>
        <summary className={`cursor-pointer text-[9px] font-semibold ${styles.cardTextMuted} select-none`}>
          {t('copilot.msg.toolsUsed', { count: names.length })}
        </summary>
        <div className="mt-1.5 flex flex-wrap gap-1">
          {names.map((name) => (
            <span
              key={name}
              className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded font-mono text-[9px] ${styles.badgeBg} ${styles.accentText}`}
            >
              <Wrench size={9} />
              {name}
            </span>
          ))}
        </div>
      </details>
    );
  };

  const renderText = (msg: CopilotMessage) => (
    <div className="whitespace-pre-line space-y-1">
      {msg.text.split('\n').map((line, i) => (
        <Fragment key={`${msg.id}-${i}`}>
          {parseInline(line, `${msg.id}-${i}`, `${styles.cardText} font-extrabold`, `${styles.badgeBg} ${styles.cardText}`)}
          {i < msg.text.split('\n').length - 1 && <br />}
        </Fragment>
      ))}
    </div>
  );

  return (
    <div
      ref={containerRef}
      onScroll={onScroll}
      className={`flex-1 overflow-y-auto p-4 space-y-4 ${styles.appBg}`}
      data-testid="copilot-message-list"
    >
      {messages.map((msg) => {
        const isUser = msg.sender === 'user';
        return (
          <div key={msg.id} className={`flex flex-col ${isUser ? 'items-end' : 'items-start'}`} data-testid={`copilot-msg-${msg.sender}`}>
            <div className={`flex items-center gap-1.5 text-[9px] ${styles.cardTextMuted} mb-1 font-semibold`}>
              {isUser ? <User size={10} className={styles.cardTextMuted} /> : <Bot size={10} className={styles.accentText} />}
              <span>{isUser ? userLabel : agentLabel}</span>
              <span>•</span>
              <span>{msg.timestamp}</span>
              {msg.degraded && (
                <span className={`px-1 rounded text-[8px] ${styles.badgeBg} ${styles.warningText}`}>
                  {t('copilot.msg.degradedBadge')}
                </span>
              )}
              {msg.status === 'aborted' && (
                <span className={`px-1 rounded text-[8px] ${styles.badgeBg} ${styles.warningText}`}>
                  {t('copilot.msg.abortedBadge')}
                </span>
              )}
            </div>

            <div
              className={`max-w-[85%] rounded-2xl px-3 py-2.5 text-xs leading-relaxed shadow-xs ${
                isUser
                  ? `${styles.accentBg} ${styles.accentSolidText} rounded-tr-none font-medium`
                  : `${styles.cardBg} ${styles.cardText} border ${styles.cardBorder} rounded-tl-none font-normal`
              }`}
            >
              {renderText(msg)}
              {!isUser && renderSteps(msg)}

              {!isUser && msg.usage && (
                <div className={`mt-2 pt-2 border-t ${styles.appBorder} flex flex-wrap gap-x-3 gap-y-1 text-[9px] font-mono ${styles.cardTextMuted}`}>
                  <span>{t('copilot.usage.prompt')}: {formatTokens(msg.usage.promptTokens, unreported)}</span>
                  <span>{t('copilot.usage.completion')}: {formatTokens(msg.usage.completionTokens, unreported)}</span>
                </div>
              )}

              {!isUser && msg.traceId && (
                <div className={`mt-1.5 flex items-center gap-1 text-[9px] font-mono ${styles.cardTextMuted}`}>
                  <span>traceId:</span>
                  <code className={`px-1 rounded ${styles.badgeBg} select-text`}>{msg.traceId}</code>
                </div>
              )}

              {!isUser && msg.citations && msg.citations.length > 0 && (
                <div className={`mt-1.5 flex flex-wrap gap-1 text-[9px] ${styles.cardTextMuted}`}>
                  {msg.citations.map((c) => (
                    <span key={c.index} className={`px-1 rounded font-mono ${styles.badgeBg} ${styles.accentText}`}>
                      [{c.index}] {c.frame.caliberId !== '-' ? c.frame.caliberId : c.frame.forecastRunId}
                    </span>
                  ))}
                </div>
              )}

              {!isUser && msg.errorReason && (
                <div className="mt-2 pt-2 border-t" data-testid="copilot-msg-error">
                  <ErrorPanel
                    reason={msg.errorReason}
                    traceId={msg.traceId ?? null}
                    onRetry={msg.retryable && onRetry ? () => onRetry(msg) : undefined}
                  />
                </div>
              )}

              {msg.isExecuting && (
                <div className={`mt-3 pt-2.5 border-t ${styles.appBorder} flex flex-col gap-1 text-[9px] font-mono ${styles.cardTextMuted}`}>
                  <div className={`flex items-center gap-1.5 font-bold ${styles.accentText}`}>
                    <span className={`w-1.5 h-1.5 rounded-full ${styles.accentBg} animate-ping`} />
                    <span>{executing}</span>
                  </div>
                </div>
              )}

              {!isUser && msg.text.trim().length > 0 && (
                <div className="mt-1.5 flex justify-end">
                  <button
                    type="button"
                    onClick={() => { void handleCopy(msg.id, msg.text); }}
                    aria-label={t('copilot.msg.copy')}
                    title={t('copilot.msg.copy')}
                    className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[9px] ${styles.cardTextMuted} hover:opacity-80 cursor-pointer`}
                  >
                    {copiedId === msg.id ? <Check size={10} /> : <Copy size={10} />}
                    {copiedId === msg.id ? t('copilot.msg.copied') : t('copilot.msg.copy')}
                  </button>
                </div>
              )}
            </div>
          </div>
        );
      })}

      {/* 流式气泡：SSE delta 累计正文 */}
      {liveText !== undefined && liveText.length > 0 && (
        <div className="flex flex-col items-start" data-testid="copilot-live-bubble">
          <div className={`flex items-center gap-1 text-[9px] ${styles.cardTextMuted} mb-1 font-semibold`}>
            <Bot size={10} className={styles.accentText} />
            <span>{t('copilot.chat.typing')}</span>
            {liveStepCount > 0 && (
              <span className={`px-1 rounded text-[8px] ${styles.badgeBg} ${styles.accentText}`}>
                {t('copilot.msg.toolsUsed', { count: liveStepCount })}
              </span>
            )}
          </div>
          <div className={`max-w-[85%] ${styles.cardBg} ${styles.cardText} rounded-2xl rounded-tl-none px-3 py-2.5 text-xs leading-relaxed border ${styles.cardBorder} shadow-xs`}>
            <div className="whitespace-pre-line">
              {liveText}
              <span className={`inline-block w-1 h-3 ml-0.5 align-middle animate-pulse ${styles.accentBg}`} />
            </div>
          </div>
        </div>
      )}

      {isTyping && (
        <div className="flex flex-col items-start">
          <div className={`flex items-center gap-1 text-[9px] ${styles.cardTextMuted} mb-1 font-semibold`}>
            <Bot size={10} className={styles.accentText} />
            <span>{t('copilot.chat.typing')}</span>
          </div>
          <div className={`${styles.cardBg} rounded-2xl px-4 py-3 border ${styles.cardBorder} rounded-tl-none shadow-xs`}>
            <div className="flex gap-1.5">
              <span className={`w-2 h-2 rounded-full ${styles.cardTextMuted} animate-bounce`} style={{ animationDelay: '0ms' }} />
              <span className={`w-2 h-2 rounded-full ${styles.cardTextMuted} animate-bounce`} style={{ animationDelay: '150ms' }} />
              <span className={`w-2 h-2 rounded-full ${styles.cardTextMuted} animate-bounce`} style={{ animationDelay: '300ms' }} />
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
