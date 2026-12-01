/**
 * 上下文 chips（P2-2 拆分件）。
 *
 * <p>展示当前页面路径，并说明它已被注入 `systemPrompt` —— 该键由后端
 * `AgentLoopController#buildConfig` 读取（源码核实），故这里是真实注入而非装饰。
 * 若日后后端忽略该字段，必须同步改文案或移除，不得保留「声称注入」。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React from 'react';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';

interface CopilotContextChipsProps {
  /** 当前页面路径（注入 systemPrompt 的同一值，保证展示与实际一致） */
  pathname: string;
}

export default function CopilotContextChips({ pathname }: CopilotContextChipsProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  return (
    <div
      className={`px-3 py-1.5 border-b ${styles.cardBorder} ${styles.cardBg} shrink-0 flex items-center gap-1.5 text-[9px] ${styles.cardTextMuted}`}
      data-testid="copilot-context-chips"
    >
      <span className="font-semibold shrink-0">{t('copilot.ctx.title')}:</span>
      <span className={`px-1.5 py-0.5 rounded font-mono truncate ${styles.badgeBg} ${styles.badgeText}`}>
        {pathname}
      </span>
    </div>
  );
}
