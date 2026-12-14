/**
 * StepBasic — 向导第 1 步：基本信息（2026-12-11 批）。
 *
 * <p>本步「下一步」触发 DRAFT 创建（用户裁决：第 1 步完成即落库），
 * 失败停在本步原样报错（含 traceId），输入保留，不造本地 id。</p>
 *
 * <p>模板预填（自原 NewScenarioModal 承接）：chips 来自真实端点
 * {@code GET /api/v1/workspace/scenario-templates}，选中即预填业务目标并只读回显
 * 成功标准；空列表如实提示，不造演示模板。</p>
 */
import React, { useEffect, useMemo, useState } from 'react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { fetchScenarioTemplates, type ScenarioTemplateVO } from '../../../services/scenarioConfigClient';
import logger from '../../../services/logger';
import type { BasicInfo } from './useScenarioDraft';

interface Props {
  value: BasicInfo;
  onChange: (next: BasicInfo) => void;
  disabled?: boolean;
  /** 定义页扩展字段：描述 + 成功标准（逐行）；新建向导不传 */
  showExtended?: boolean;
}

const PRIORITIES = ['HIGH', 'MEDIUM', 'LOW'] as const;

/** 从模板 definitionDefaults 取预填值（真实字段，取不到即空，不造值）。 */
function presetOf(tpl: ScenarioTemplateVO | null): { goal: string; criteria: string[] } {
  const d = (tpl?.definitionDefaults ?? {}) as Record<string, unknown>;
  const goal = typeof d.goalStatement === 'string' ? d.goalStatement : '';
  const raw = Array.isArray(d.successCriteria) ? d.successCriteria : [];
  const criteria = raw.filter((x): x is string => typeof x === 'string');
  return { goal, criteria };
}

export default function StepBasic({ value, onChange, disabled, showExtended }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const [templates, setTemplates] = useState<ScenarioTemplateVO[]>([]);
  const [tplLoading, setTplLoading] = useState(true);
  const [tplError, setTplError] = useState<string | null>(null);
  const [selectedTplId, setSelectedTplId] = useState('');

  useEffect(() => {
    let cancelled = false;
    setTplLoading(true);
    fetchScenarioTemplates()
      .then((rows) => { if (!cancelled) setTemplates(Array.isArray(rows) ? rows : []); })
      .catch((e: unknown) => {
        if (!cancelled) setTplError(e instanceof Error ? e.message : String(e));
        logger.error('wizard-templates', e);
      })
      .finally(() => { if (!cancelled) setTplLoading(false); });
    return () => { cancelled = true; };
  }, []);

  const selectedTpl = useMemo(
    () => templates.find((x) => x.id === selectedTplId) ?? null,
    [templates, selectedTplId],
  );
  const preset = presetOf(selectedTpl);

  /** 选模板：真实 defaults 预填目标；再点一次取消（回到空白）。 */
  const pickTpl = (tpl: ScenarioTemplateVO) => {
    if (disabled) return;
    if (tpl.id === selectedTplId) {
      setSelectedTplId('');
      return;
    }
    setSelectedTplId(tpl.id ?? '');
    const p = presetOf(tpl);
    const next: BasicInfo = { ...value };
    if (p.goal) next.businessGoal = p.goal;
    if (!value.name.trim() && tpl.name) next.name = tpl.name;
    onChange(next);
  };

  const labelCls = `text-xs font-semibold ${styles.cardText} mb-1 block`;
  const inputCls = `w-full text-xs rounded border px-2.5 py-1.5 ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}`;
  const tipCls = `text-[10px] ${styles.cardTextMuted}`;

  return (
    <div className="grid gap-3 sm:grid-cols-2" data-testid="wizard-step-basic">
      <div className="sm:col-span-2">
        <label className={labelCls}>{t('workspace.create.tpl')}</label>
        {tplLoading && <p className={`${tipCls} py-1`}>{t('workspace.create.tpl_loading')}</p>}
        {!tplLoading && tplError && (
          <p className={`text-[10px] ${styles.dangerText} py-1`}>{t('workspace.new.kb.loadFailed', { msg: tplError })}</p>
        )}
        {!tplLoading && !tplError && templates.length === 0 && (
          <p className={`${tipCls} py-1`}>{t('workspace.create.tpl_empty')}</p>
        )}
        {!tplLoading && !tplError && templates.length > 0 && (
          <div className="flex flex-wrap gap-1.5 max-h-24 overflow-y-auto">
            {templates.map((tp) => (
              <button
                key={tp.id ?? tp.name}
                type="button"
                disabled={disabled}
                onClick={() => pickTpl(tp)}
                title={tp.description ?? ''}
                className={`px-2.5 py-1 text-[11px] font-semibold rounded border transition cursor-pointer disabled:opacity-60 ${
                  selectedTplId === tp.id
                    ? `${styles.accentBg} ${styles.accentSolidText}`
                    : `${styles.cardBorder} ${styles.cardText} hover:opacity-80`
                }`}
              >
                {tp.name ?? tp.id}
              </button>
            ))}
          </div>
        )}
        <p className={`mt-1 ${tipCls}`}>{t('workspace.create.tpl_hint')}</p>
      </div>

      <div className="sm:col-span-2">
        <label className={labelCls} htmlFor="wizard-name">{t('workspace.new.basic.name')} *</label>
        <input
          id="wizard-name"
          data-testid="wizard-name"
          className={inputCls}
          value={value.name}
          maxLength={255}
          disabled={disabled}
          placeholder={t('workspace.new.basic.namePh')}
          onChange={(e) => onChange({ ...value, name: e.target.value })}
        />
      </div>
      <div>
        <label className={labelCls} htmlFor="wizard-dept">{t('workspace.new.basic.department')}</label>
        <input
          id="wizard-dept"
          className={inputCls}
          value={value.department}
          disabled={disabled}
          placeholder={t('workspace.new.basic.departmentPh')}
          onChange={(e) => onChange({ ...value, department: e.target.value })}
        />
      </div>
      <div>
        <label className={labelCls} htmlFor="wizard-priority">{t('workspace.new.basic.priority')}</label>
        <select
          id="wizard-priority"
          className={inputCls}
          value={value.priority}
          disabled={disabled}
          onChange={(e) => onChange({ ...value, priority: e.target.value })}
        >
          {PRIORITIES.map((p) => (
            <option key={p} value={p}>{t(`workspace.new.basic.priority.${p.toLowerCase()}`)}</option>
          ))}
        </select>
      </div>
      <div className="sm:col-span-2">
        <label className={labelCls} htmlFor="wizard-goal">{t('workspace.new.basic.goal')}</label>
        <textarea
          id="wizard-goal"
          className={`${inputCls} min-h-[64px]`}
          value={value.businessGoal}
          disabled={disabled}
          placeholder={t('workspace.new.basic.goalPh')}
          onChange={(e) => onChange({ ...value, businessGoal: e.target.value })}
        />
      </div>

      {showExtended && (
        <>
          <div className="sm:col-span-2">
            <label className={labelCls} htmlFor="wizard-description">{t('workspace.def.basic.description')}</label>
            <textarea
              id="wizard-description"
              data-testid="wizard-description"
              className={`${inputCls} min-h-[56px]`}
              value={value.description ?? ''}
              disabled={disabled}
              onChange={(e) => onChange({ ...value, description: e.target.value })}
            />
          </div>
          <div className="sm:col-span-2">
            <div className="flex items-center justify-between gap-2">
              <label className={labelCls} htmlFor="wizard-criteria">{t('workspace.def.basic.criteria')}</label>
              <span className={`text-[10px] ${styles.cardTextMuted}`} data-testid="wizard-criteria-count">
                {t('workspace.def.basic.criteria_count', {
                  n: (value.successCriteriaText ?? '').split('\n').map((s) => s.trim()).filter(Boolean).length,
                })}
              </span>
            </div>
            <textarea
              id="wizard-criteria"
              data-testid="wizard-criteria"
              className={`${inputCls} min-h-[64px]`}
              value={value.successCriteriaText ?? ''}
              disabled={disabled}
              onChange={(e) => onChange({ ...value, successCriteriaText: e.target.value })}
            />
          </div>
        </>
      )}

      {preset.criteria.length > 0 && (
        <div className="sm:col-span-2">
          <label className={labelCls}>{t('workspace.create.tpl_criteria')}</label>
          <ul className={`text-[11px] ${styles.cardTextMuted} list-disc pl-4 space-y-0.5`}>
            {preset.criteria.map((c) => <li key={c}>{c}</li>)}
          </ul>
        </div>
      )}

      <p className={`sm:col-span-2 ${tipCls}`}>{t('workspace.new.basic.hint')}</p>
    </div>
  );
}
