/**
 * WorkbenchContextChip — 「返回场景」上下文 chip（2026-12-07 场景驱动改造 A 批）。
 *
 * <p>挂在全局 Topbar（唯一应用壳，天然覆盖全部接收页），当 URL 携带合法
 * `?ctx=workbench&scenarioId=…` 时渲染；无上下文/非法值不渲染（禁猜、禁报错）。
 * 上下文契约单源见 `navigation/contextParams.ts`。</p>
 *
 * <p>不主动清理 ctx 参数：前进/后退与刷新的行为保持一致；用户点 chip 回跳即离开。</p>
 */
import React from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { CornerUpLeft } from 'lucide-react';
import { useTheme } from '../ThemeContext';
import { useLanguage } from '../LanguageContext';
import { parseContext, buildReturnLink } from '../../navigation/contextParams';

export default function WorkbenchContextChip() {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const location = useLocation();
  const navigate = useNavigate();

  const ctx = parseContext(new URLSearchParams(location.search));
  if (!ctx) return null;

  return (
    <button
      type="button"
      onClick={() => navigate(buildReturnLink(ctx))}
      title={t('topbar.ctx.return_hint')}
      className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border text-[11px] font-bold cursor-pointer transition shrink-0 ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg} hover:opacity-80`}
    >
      <CornerUpLeft size={12} />
      {t('topbar.ctx.return')}
    </button>
  );
}
