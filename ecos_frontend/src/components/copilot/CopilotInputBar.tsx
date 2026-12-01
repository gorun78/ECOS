/**
 * AIP Copilot — 输入栏（P0 改造）
 *
 * <p>2026-11-30：由单行 `<input>` 升级为自增高 `<textarea>`，并补键盘语义：</p>
 * <ul>
 *   <li>`Enter` 发送；`Shift+Enter` 换行；</li>
 *   <li>`Cmd/Ctrl+Enter` 亦发送（对齐 ChatGPT / Linear 习惯）；</li>
 *   <li>运行中显示「停止」按钮（**停止的是本地接收**，服务端可能已执行，
 *       文案不得写成「取消任务」）。</li>
 * </ul>
 *
 * <p>纯展示组件：不做任何网络调用。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useCallback, useEffect, useRef } from 'react';
import { Send, Square } from 'lucide-react';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';

interface CopilotInputBarProps {
  value: string;
  onChange: (v: string) => void;
  onSubmit: (e: React.FormEvent) => void;
  disabled: boolean;
  /** 运行中：显示停止按钮 */
  running?: boolean;
  /** 停止本地接收 */
  onStop?: () => void;
  /** 智能体选择器插槽（2026-12-01 用户裁决：由顶部条移到输入框旁） */
  agentSlot?: React.ReactNode;
}

/** 自增高上限（约 6 行），超出后内部滚动 */
const MAX_HEIGHT_PX = 132;

export default function CopilotInputBar({ value, onChange, onSubmit, disabled, running, onStop, agentSlot }: CopilotInputBarProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);

  // 自增高：先复位再按内容撑开，避免删除文本时不回落
  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, MAX_HEIGHT_PX)}px`;
  }, [value]);

  const handleKeyDown = useCallback((e: React.KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key !== 'Enter') return;
    if (e.shiftKey && !(e.metaKey || e.ctrlKey)) return; // Shift+Enter 落换行
    e.preventDefault();
    if (!value.trim() || disabled) return;
    onSubmit(e as unknown as React.FormEvent);
  }, [value, disabled, onSubmit]);

  return (
    <form
      onSubmit={onSubmit}
      className={`border-t ${styles.appBorder} p-3 ${styles.cardBg} shrink-0 flex items-end gap-2`}
    >
      {agentSlot}
      <textarea
        ref={textareaRef}
        rows={1}
        placeholder={t('copilot.chat.placeholder')}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onKeyDown={handleKeyDown}
        disabled={disabled}
        aria-label={t('copilot.chat.placeholder')}
        data-testid="copilot-input"
        className={`flex-1 min-h-9 max-h-[132px] px-3 py-2 resize-none ${styles.inputBg} border ${styles.inputBorder} rounded-lg text-xs ${styles.inputText} placeholder:${styles.placeholderText} focus:outline-hidden focus:ring-1 ${styles.accentRing} transition-all disabled:opacity-50 disabled:cursor-not-allowed leading-relaxed`}
      />
      {running && onStop ? (
        <button
          type="button"
          onClick={onStop}
          aria-label={t('copilot.chat.stop')}
          title={t('copilot.chat.stop')}
          data-testid="copilot-stop"
          className={`h-9 w-9 shrink-0 ${styles.dangerBg} ${styles.dangerText} border ${styles.cardBorder} rounded-lg flex items-center justify-center hover:opacity-85 transition-colors cursor-pointer`}
        >
          <Square size={12} />
        </button>
      ) : null}
      <button
        type="submit"
        disabled={!value.trim() || disabled}
        aria-label={t('copilot.chat.runAgent')}
        className={`h-9 w-9 shrink-0 ${styles.accentBg} ${styles.accentSolidText} rounded-lg flex items-center justify-center hover:opacity-90 transition-opacity cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed`}
      >
        <Send size={13} />
      </button>
    </form>
  );
}
