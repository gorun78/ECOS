/**
 * Copilot 步骤横幅（P1 拆分件）：自动化场景执行中的 `currentStep`。
 *
 * <p>仅由 4 条真实安全场景写入（`useAipAutomation`），不用于假装流式进度。
 * 流式进度由消息区的流式气泡承担，两者不混用。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React from 'react';
import { Loader2 } from 'lucide-react';
import { useLanguage } from '../LanguageContext';
import { useTheme } from '../ThemeContext';

interface CopilotStepBannerProps {
  /** 非空才渲染 */
  step: string;
}

export default function CopilotStepBanner({ step }: CopilotStepBannerProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  if (!step) return null;
  return (
    <div
      className={`${styles.badgeBg} px-3 py-2 flex items-center gap-2 text-[10px] font-mono shrink-0 border-b ${styles.cardBorder}`}
      data-testid="copilot-step-banner"
    >
      <Loader2 size={12} className={`animate-spin ${styles.accentText}`} />
      <span className={`flex-1 font-bold ${styles.cardText}`}>{step}</span>
      <span className={`px-1.5 py-0.5 rounded text-[8px] ${styles.badgeText}`}>{t('copilot.step.badge')}</span>
    </div>
  );
}
