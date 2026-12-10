/**
 * DefinitionWizardNav — 场景定义页的粘性步骤轨 + 发布就绪清单（2026-12-07 重构批）。
 *
 * <p>交互设计意图（针对 431 行单列长表单的三个痛点）：</p>
 * <ul>
 *   <li><b>迷失感</b>：单选长滚动无定位 → 三区锚点轨常驻，滚到哪亮哪（IntersectionObserver，零依赖）；</li>
 *   <li><b>无知感</b>：不知道还差什么才能发布 → 就绪清单实时算缺口，红/黄/绿三态；</li>
 *   <li><b>摩擦感</b>：保存/发布沉在页面最底 → 操作按钮提升到轨内常驻可点。</li>
 * </ul>
 * <p>三区为「连续编辑」而非分步向导：全部控件始终挂载（E2E 契约 + 跨区参照不受阻）。</p>
 */
import React from 'react';
import { AlertTriangle, CheckCircle2, CircleDashed, Loader2, Save, Send } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';

export type DefZoneKey = 'goal' | 'assets' | 'publish';

export interface ReadinessItem {
  key: string;
  /** i18n key：缺口/完成文案 */
  labelKey: string;
  done: boolean;
  /** true=阻断发布（红），false=建议项（黄） */
  blocking: boolean;
}

interface Props {
  activeZone: DefZoneKey;
  readiness: ReadinessItem[];
  bindingCount: number;
  saving: boolean;
  publishing: boolean;
  onJump: (zone: DefZoneKey) => void;
  onSave: () => void;
  onPublish: () => void;
}

const ZONES: Array<{ key: DefZoneKey; labelKey: string }> = [
  { key: 'goal', labelKey: 'workspace.def.zone.goal' },
  { key: 'assets', labelKey: 'workspace.def.zone.assets' },
  { key: 'publish', labelKey: 'workspace.def.zone.publish' },
];

export default function DefinitionWizardNav({
  activeZone, readiness, bindingCount, saving, publishing, onJump, onSave, onPublish,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const blockers = readiness.filter((r) => !r.done && r.blocking).length;
  const gaps = readiness.filter((r) => !r.done && !r.blocking).length;
  const ready = blockers === 0;

  return (
    <div
      className={`sticky top-0 z-20 -mx-4 px-4 py-2 border-b backdrop-blur ${styles.cardBg} ${styles.cardBorder}`}
      role="navigation"
      aria-label={t('workspace.def.wizard.aria')}
    >
      <div className="flex items-center gap-1.5 flex-wrap">
        {/* 三区步骤轨：序号圆点 + 名称；active 高亮，完成态（该区无阻断缺口）打勾 */}
        {ZONES.map((z, i) => {
          const active = activeZone === z.key;
          return (
            <React.Fragment key={z.key}>
              {i > 0 && <span className={`w-4 h-px shrink-0 ${styles.cardBorder} border-t`} aria-hidden />}
              <button
                type="button"
                onClick={() => onJump(z.key)}
                aria-current={active ? 'step' : undefined}
                className={`inline-flex items-center gap-1.5 px-2 py-1 rounded-md text-[11px] font-bold cursor-pointer transition ${
                  active
                    ? `${styles.accentText} ${styles.badgeBg} border ${styles.accentBorder}`
                    : `${styles.cardTextMuted} hover:opacity-80 border border-transparent`
                }`}
              >
                <span className={`h-4 w-4 rounded-full flex items-center justify-center text-[9px] font-mono shrink-0 ${
                  active ? `${styles.accentBg} ${styles.accentSolidText}` : `${styles.badgeBg} border ${styles.cardBorder}`
                }`}>
                  {i + 1}
                </span>
                {t(z.labelKey)}
              </button>
            </React.Fragment>
          );
        })}

        {/* 中部：就绪度摘要（阻断数/建议数/已绑定资产数） */}
        <span
          className={`ml-1 inline-flex items-center gap-1 text-[10px] font-mono px-1.5 py-0.5 rounded border ${
            blockers > 0
              ? `${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`
              : gaps > 0
                ? `${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`
                : `${styles.successBg} ${styles.successText} ${styles.successBorder}`
          }`}
          data-testid="def-readiness-summary"
        >
          {blockers > 0 ? <AlertTriangle size={10} /> : <CheckCircle2 size={10} />}
          {t('workspace.def.readiness.summary', { blockers, gaps, assets: bindingCount })}
        </span>

        {/* 右侧：保存/发布常驻（原沉底按钮上移，底栏保留同功能副本） */}
        <div className="ml-auto flex items-center gap-1.5 shrink-0">
          <button
            type="button"
            disabled={saving || publishing}
            onClick={onSave}
            className={`inline-flex items-center gap-1 px-2.5 py-1 rounded border text-[11px] font-bold cursor-pointer disabled:opacity-50 ${styles.cardBg} ${styles.cardText} ${styles.cardBorder}`}
          >
            {saving ? <Loader2 size={11} className="animate-spin" /> : <Save size={11} />}
            {saving ? t('workspace.def.saving') : t('workspace.def.save')}
          </button>
          <button
            type="button"
            disabled={saving || publishing || !ready}
            onClick={onPublish}
            title={ready ? t('workspace.def.publish_hint') : t('workspace.def.readiness.blocked_hint')}
            className={`inline-flex items-center gap-1 px-2.5 py-1 rounded border text-[11px] font-bold cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed ${styles.accentBg} ${styles.accentSolidText} ${styles.accentBorder}`}
          >
            {publishing ? <Loader2 size={11} className="animate-spin" /> : <Send size={11} />}
            {publishing ? t('workspace.def.publishing') : t('workspace.def.publish')}
          </button>
        </div>
      </div>

      {/* 就绪清单：只显示未完成项（全绿时一行收起，避免噪声） */}
      {readiness.some((r) => !r.done) && (
        <ul className="mt-1.5 flex items-center gap-3 flex-wrap text-[10px]" data-testid="def-readiness-list">
          {readiness.filter((r) => !r.done).map((r) => (
            <li
              key={r.key}
              className={`inline-flex items-center gap-1 ${r.blocking ? styles.dangerText : styles.warningText}`}
            >
              <CircleDashed size={9} />
              {t(r.labelKey)}
              <span className="opacity-60">{r.blocking ? t('workspace.def.readiness.blocking') : t('workspace.def.readiness.suggest')}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
