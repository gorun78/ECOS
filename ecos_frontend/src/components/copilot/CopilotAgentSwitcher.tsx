/**
 * Copilot 智能体选择器（下拉形态）。
 *
 * <p>2026-12-01 用户裁决：由顶部横向 6 按钮条改为**输入框旁的下拉按钮**，
 * 收起时只显示当前智能体（图标 + 名称），点击展开列表。目的：把纵向空间还给消息区。</p>
 *
 * <p>语义保持不变：默认智能体由当前路由决定，手动选择可临时覆盖，路由变化后回到默认。
 * 展开态用 `role="listbox"` + `role="option"`，并支持 Esc 收起、点击外部收起。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ChevronDown } from 'lucide-react';
import { Icon } from '../LucideIcon';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';
import type { CopilotAgentInfo } from '../../services/copilotApi';

/** 引擎 → 图标（静态表，避免 switch 分支）。 */
const ICON_BY_ENGINE: Record<string, string> = {
  'data-engine': 'Database',
  'ontology-engine': 'Boxes',
  'kb-engine': 'BookOpen',
  'ai-engine': 'Cpu',
  workspace: 'Briefcase',
  'security-engine': 'ShieldCheck',
};

interface CopilotAgentSwitcherProps {
  agents: CopilotAgentInfo[];
  selectedId: string;
  onSelect: (agentId: string) => void;
  disabled?: boolean;
}

export default function CopilotAgentSwitcher({ agents, selectedId, onSelect, disabled }: CopilotAgentSwitcherProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [open, setOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement | null>(null);

  // 点击外部 / Esc 收起
  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (!rootRef.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey, true);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey, true);
    };
  }, [open]);

  const handlePick = useCallback((id: string) => {
    setOpen(false);
    onSelect(id);
  }, [onSelect]);

  if (agents.length === 0) return null;

  const current = agents.find((a) => a.id === selectedId) ?? agents[0];
  const currentIcon = ICON_BY_ENGINE[current.engine] || 'Bot';

  return (
    <div ref={rootRef} className="relative shrink-0">
      <button
        type="button"
        onClick={() => { if (!disabled) setOpen((v) => !v); }}
        disabled={disabled}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label={t('copilot.agent.select')}
        title={current.description}
        data-testid="copilot-agent-trigger"
        className={`h-9 inline-flex items-center gap-1 px-2 rounded-lg border text-[10px] font-bold transition-colors cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed ${
          open
            ? `${styles.accentBg} ${styles.accentSolidText} ${styles.accentBorder}`
            : `${styles.inputBg} ${styles.cardTextMuted} ${styles.inputBorder} hover:opacity-80`
        }`}
      >
        <Icon name={currentIcon} size={12} />
        <span className="max-w-[72px] truncate">{current.name}</span>
        <ChevronDown size={11} className={open ? 'rotate-180 transition-transform' : 'transition-transform'} />
      </button>

      {open && (
        <div
          role="listbox"
          aria-label={t('copilot.agent.select')}
          data-testid="copilot-agent-menu"
          className={`absolute bottom-full left-0 mb-1.5 w-52 max-h-64 overflow-y-auto rounded-xl border ${styles.cardBorder} ${styles.cardBg} shadow-xl z-10 py-1`}
        >
          {agents.map((agent) => {
            const active = agent.id === current.id;
            return (
              <button
                type="button"
                key={agent.id}
                role="option"
                aria-selected={active}
                title={agent.description}
                onClick={() => handlePick(agent.id)}
                className={`w-full flex items-start gap-2 px-2.5 py-2 text-left transition-colors cursor-pointer ${
                  active ? styles.badgeBg : `opacity-90 hover:opacity-100`
                }`}
              >
                <Icon
                  name={ICON_BY_ENGINE[agent.engine] || 'Bot'}
                  size={12}
                  className={`mt-0.5 shrink-0 ${active ? styles.accentText : styles.cardTextMuted}`}
                />
                <span className="min-w-0 flex-1">
                  <span className={`block text-[10px] font-bold truncate ${active ? styles.accentText : styles.cardText}`}>
                    {agent.name}
                  </span>
                  {agent.description && (
                    <span className={`block text-[9px] leading-snug line-clamp-2 ${styles.cardTextMuted}`}>
                      {agent.description}
                    </span>
                  )}
                </span>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
