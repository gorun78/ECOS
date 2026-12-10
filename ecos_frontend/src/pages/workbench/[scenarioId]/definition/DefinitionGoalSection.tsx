/**
 * DefinitionGoalSection — 定义页第一区「目标与范围」（2026-12-07 重构批，自 DefinitionTab 抽取）。
 *
 * <p>交互改进：</p>
 * <ul>
 *   <li>业务目标从单行 input 升为 textarea（长句目标原文被截断是旧版最常见的编辑挫折）；</li>
 *   <li>成功标准实时计数（发布校验以「≥1 条」为阻断项，用户必须看得见）；</li>
 *   <li>必填项（名称）标红星并在空值时给出就地提示，不等到点发布才报错。</li>
 * </ul>
 */
import React from 'react';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';

interface Props {
  isMobile: boolean;
  name: string;
  department: string;
  businessGoal: string;
  priority: string;
  description: string;
  criteriaText: string;
  onChange: {
    name: (v: string) => void;
    department: (v: string) => void;
    businessGoal: (v: string) => void;
    priority: (v: string) => void;
    description: (v: string) => void;
    criteriaText: (v: string) => void;
  };
}

export default function DefinitionGoalSection({
  isMobile, name, department, businessGoal, priority, description, criteriaText, onChange,
}: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const criteriaCount = criteriaText.split('\n').map((s) => s.trim()).filter(Boolean).length;
  const inputCls = `w-full text-xs rounded border px-2.5 py-1.5 ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}`;

  return (
    <section id="def-zone-goal" className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4 scroll-mt-24`}>
      <div className="flex items-center justify-between mb-3 gap-2 flex-wrap">
        <h3 className={`text-sm font-bold ${styles.cardText}`}>{t('workspace.def.basic.title')}</h3>
        <span className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.def.zone.goal.desc')}</span>
      </div>
      <div className={`grid gap-3 ${isMobile ? 'grid-cols-1' : 'grid-cols-2'}`}>
        <label className="space-y-1">
          <span className={`text-xs ${styles.cardTextMuted}`}>
            {t('workspace.def.basic.name')}
            <span className={styles.dangerText} aria-hidden> *</span>
          </span>
          <input
            value={name}
            onChange={(e) => onChange.name(e.target.value)}
            aria-required
            aria-invalid={!name.trim()}
            className={`${inputCls} ${!name.trim() ? styles.dangerBorder : ''}`}
          />
          {!name.trim() && (
            <span className={`text-[10px] ${styles.dangerText}`} role="alert">{t('workspace.def.basic.name_required')}</span>
          )}
        </label>
        <label className="space-y-1">
          <span className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.def.basic.department')}</span>
          <input value={department} onChange={(e) => onChange.department(e.target.value)} className={inputCls} />
        </label>
        <label className="space-y-1 col-span-full">
          <span className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.def.basic.goal')}</span>
          <textarea
            value={businessGoal}
            onChange={(e) => onChange.businessGoal(e.target.value)}
            rows={2}
            placeholder={t('workspace.def.basic.goal_ph')}
            className={inputCls}
          />
        </label>
        <label className="space-y-1">
          <span className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.def.basic.priority')}</span>
          <select value={priority} onChange={(e) => onChange.priority(e.target.value)} className={inputCls}>
            {['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'].map((p) => (
              <option key={p} value={p}>{t(`workspace.def.priority.${p}`)}</option>
            ))}
          </select>
        </label>
        <label className="space-y-1">
          <span className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.def.basic.description')}</span>
          <textarea
            value={description}
            onChange={(e) => onChange.description(e.target.value)}
            rows={2}
            className={inputCls}
          />
        </label>
        <label className="space-y-1 col-span-full">
          <span className={`text-xs ${styles.cardTextMuted} inline-flex items-center gap-1.5`}>
            {t('workspace.def.basic.criteria')}
            <span
              className={`text-[9px] font-mono px-1 py-0.5 rounded border ${
                criteriaCount > 0
                  ? `${styles.successBg} ${styles.successText} ${styles.successBorder}`
                  : `${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`
              }`}
            >
              {t('workspace.def.basic.criteria_count', { n: criteriaCount })}
            </span>
          </span>
          <textarea
            value={criteriaText}
            onChange={(e) => onChange.criteriaText(e.target.value)}
            rows={3}
            placeholder={t('workspace.def.basic.criteria_ph')}
            className={inputCls}
          />
        </label>
      </div>
    </section>
  );
}
