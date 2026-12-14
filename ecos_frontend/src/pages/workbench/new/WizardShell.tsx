/**
 * WizardShell — 新建场景四步向导的骨架（2026-12-11 批）。
 *
 * <p>步骤条（可点回退，仅允许退回已到过的步骤）+ 底栏（取消 / 上一步 / 下一步）。
 * 离线、权限横幅在此统一渲染；单步内容由子组件各自处理 loading/error/empty。</p>
 */
import React from 'react';
import { ArrowLeft, ArrowRight, Check, X } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';

export const WIZARD_STEP_KEYS = ['basic', 'knowledge', 'model', 'review'] as const;
export type WizardStepKey = (typeof WIZARD_STEP_KEYS)[number];

interface Props {
  stepIndex: number;
  maxReached: number;
  offline: boolean;
  permissionDenied: boolean;
  busy: boolean;
  nextDisabled: boolean;
  nextLabelKey?: string;
  /** 页面标题 i18n key（定义页传 workspace.def.title；默认新建向导标题） */
  titleKey?: string;
  /** 是否渲染右上「取消」（L2 定义页无取消场景，传 false） */
  showCancel?: boolean;
  /** 底栏附加区（渲染在「下一步」左侧；定义页放置 保存/发布定义） */
  footerExtra?: React.ReactNode;
  onJump: (index: number) => void;
  onPrev: () => void;
  onNext: () => void;
  onCancel: () => void;
  children: React.ReactNode;
}

export default function WizardShell({
  stepIndex, maxReached, offline, permissionDenied, busy, nextDisabled, nextLabelKey,
  titleKey = 'workspace.new.title', showCancel = true, footerExtra,
  onJump, onPrev, onNext, onCancel, children,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  return (
    <div className="p-4 space-y-4 max-w-5xl mx-auto" data-testid="scenario-wizard">
      <div className="flex items-center justify-between gap-2 flex-wrap">
        <h1 className={`text-sm font-extrabold ${styles.cardText}`}>{t(titleKey)}</h1>
        {showCancel && (
          <button
            type="button"
            onClick={onCancel}
            className={`inline-flex items-center gap-1 text-xs px-2.5 py-1 rounded border ${styles.cardBorder} ${styles.cardText} cursor-pointer`}
          >
            <X size={12} />
            {t('common.cancel')}
          </button>
        )}
      </div>

      {offline && (
        <div className={`px-3 py-2 rounded border text-xs ${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`}>
          {t('workspace.new.offline')}
        </div>
      )}
      {permissionDenied && (
        <div className={`px-3 py-2 rounded border text-xs ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`}>
          {t('workspace.new.permission')}
        </div>
      )}

      {/* 步骤条：横向可滚（移动端） */}
      <nav className="flex items-center gap-1.5 overflow-x-auto pb-1" aria-label={t('workspace.new.stepsAria')}>
        {WIZARD_STEP_KEYS.map((key, idx) => {
          const reachable = idx <= maxReached;
          const active = idx === stepIndex;
          return (
            <button
              key={key}
              type="button"
              disabled={!reachable || busy}
              onClick={() => reachable && onJump(idx)}
              className={`shrink-0 inline-flex items-center gap-1.5 px-2.5 py-1 text-[11px] font-semibold rounded-full border transition ${
                active ? `${styles.accentBg} ${styles.accentSolidText} border-transparent`
                  : `${styles.cardBorder} ${reachable ? styles.cardText : styles.cardTextMuted} ${reachable ? 'cursor-pointer hover:opacity-80' : 'cursor-not-allowed'}`
              }`}
              aria-current={active ? 'step' : undefined}
            >
              <span className="inline-flex items-center justify-center w-4 h-4 rounded-full border border-current text-[10px]">
                {idx < maxReached ? <Check size={10} /> : idx + 1}
              </span>
              {t(`workspace.new.step.${key}`)}
            </button>
          );
        })}
      </nav>

      <section className={`rounded-lg border ${styles.cardBorder} ${styles.cardBg} p-4`}>{children}</section>

      <div className="flex items-center justify-between gap-2">
        <button
          type="button"
          disabled={busy || stepIndex === 0}
          onClick={onPrev}
          className={`inline-flex items-center gap-1 text-xs px-3 py-1.5 rounded border ${styles.cardBorder} ${stepIndex === 0 ? styles.cardTextMuted : styles.cardText} cursor-pointer disabled:cursor-not-allowed disabled:opacity-60`}
        >
          <ArrowLeft size={12} />
          {t('workspace.new.prev')}
        </button>
        <div className="flex items-center gap-2">
          {footerExtra}
          <button
            type="button"
            disabled={busy || nextDisabled}
            onClick={onNext}
            className={`inline-flex items-center gap-1 text-xs font-bold px-4 py-1.5 rounded-lg transition ${
              busy || nextDisabled
                ? `${styles.inputBg} ${styles.cardTextMuted} cursor-not-allowed border ${styles.cardBorder}`
                : `${styles.accentBg} ${styles.accentSolidText} hover:opacity-90 cursor-pointer`
            }`}
          >
            {busy && <span className="inline-block w-3 h-3 border-2 border-current border-t-transparent rounded-full animate-spin" />}
            {t(nextLabelKey ?? 'workspace.new.next')}
            {!busy && <ArrowRight size={12} />}
          </button>
        </div>
      </div>
    </div>
  );
}
