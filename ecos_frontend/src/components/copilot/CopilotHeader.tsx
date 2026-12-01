/**
 * Copilot 抽屉头部（P1 拆分件）：图标 + 标题 + 通道标识 + 关闭。
 *
 * <p>通道标识如实反映传输模式：`json` 模式显示「非流式通道」，不得让用户
 * 以为自己在看实时流。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React from 'react';
import { Bot, X } from 'lucide-react';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';

interface CopilotHeaderProps {
  transport: 'sse' | 'json';
  onClose: () => void;
}

export default function CopilotHeader({ transport, onClose }: CopilotHeaderProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  return (
    <div className={`h-14 ${styles.sidebarBg} flex items-center justify-between px-4 shrink-0`}>
      <div className="flex items-center gap-2 min-w-0">
        <span className={`p-1.5 rounded-lg ${styles.accentBg} ${styles.accentSolidText} flex items-center justify-center`}>
          <Bot size={15} />
        </span>
        <div className="min-w-0">
          <h3 id="copilot-drawer-title" className={`text-xs font-black tracking-wide font-sans truncate ${styles.sidebarActiveText}`}>
            {t('copilot.header.title')}
          </h3>
          <span className={`text-[9px] font-mono truncate block ${styles.muted}`}>
            {transport === 'json' ? t('copilot.header.subtitleJson') : t('copilot.header.subtitle')}
          </span>
        </div>
      </div>
      <button
        type="button"
        onClick={onClose}
        aria-label={t('common.close')}
        className={`p-1.5 ${styles.muted} hover:opacity-80 rounded-lg transition-colors cursor-pointer shrink-0`}
      >
        <X size={16} />
      </button>
    </div>
  );
}
