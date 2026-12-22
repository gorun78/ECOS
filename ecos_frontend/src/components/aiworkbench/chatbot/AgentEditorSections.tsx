/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 *
 * 智能体全屏编辑的分区组件（从 AgentEditorDrawer 拆出，体积治理 ≤800 行）。
 *
 * 统一交互规范（2026-12-21 智能体界面重组）：
 *   - 每个分区复用同一 CollapsibleSection 容器（组头计数 + 折叠记忆）；
 *   - 编辑信号统一回传父级 dirty 标记，「保存」是唯一落库入口；
 *   - 无假真理：护栏参数只读已持久化值，编辑走真实 PUT，不合成演示项。
 */
import React, { useId } from 'react';
import { ChevronDown, ChevronRight } from 'lucide-react';
import type { AIPGuardrail } from '../../../types/aiworkbench';

export type Styles = Record<string, string>;

/** 统一折叠分区容器：组头含图标 + 标题 + 计数徽标 + 折叠箭头。 */
export function CollapsibleSection({
  title, icon: Icon, count, open, onToggle, hint, children, styles, badge,
}: {
  title: string;
  icon?: React.ComponentType<{ size?: number; className?: string }>;
  count?: number;
  open: boolean;
  onToggle: () => void;
  hint?: string;
  badge?: React.ReactNode;
  children: React.ReactNode;
  styles: Styles;
}) {
  const bodyId = useId();
  return (
    <section className={`rounded-xl border ${styles.cardBorder} ${styles.cardBg} overflow-hidden`}>
      <button
        type="button"
        onClick={onToggle}
        aria-expanded={open}
        aria-controls={bodyId}
        className={`w-full flex items-center gap-2 px-3.5 py-2.5 text-left cursor-pointer ${styles.accentHover}`}
      >
        {Icon && <Icon size={13} className={styles.accentText} />}
        <span className={`text-[11px] font-extrabold ${styles.cardText}`}>{title}</span>
        {typeof count === 'number' && (
          <span className={`px-1.5 py-0.5 rounded text-[9px] font-mono font-bold ${styles.badgeBg} ${styles.cardTextMuted}`}>
            {count}
          </span>
        )}
        {badge}
        <span className="ml-auto flex items-center gap-1.5">
          {hint && !open && <span className={`text-[9px] ${styles.cardTextMuted}`}>{hint}</span>}
          {open
            ? <ChevronDown size={13} className={styles.cardTextMuted} />
            : <ChevronRight size={13} className={styles.cardTextMuted} />}
        </span>
      </button>
      {open && (
        <div id={bodyId} className={`px-3.5 pb-3.5 pt-1 border-t ${styles.cardBorder}`}>
          {children}
        </div>
      )}
    </section>
  );
}

const PII_CANDIDATES = ['phone', 'idCard', 'email', 'bankCard', 'address'] as const;

/** 单条护栏的就地参数编辑卡（名称/类型只读，参数与严重级/启用态可改）。 */
export function GuardrailParamEditor({
  guardrail, bound, onToggleBind, onParamChange, onToggleEnabled, styles, t,
}: {
  guardrail: AIPGuardrail;
  bound: boolean;
  onToggleBind: () => void;
  onParamChange: (patch: Partial<AIPGuardrail>) => void;
  onToggleEnabled: () => void;
  styles: Styles;
  t: (key: string) => string;
}) {
  const params = guardrail.parameters;
  const togglePii = (type: string) => {
    const current = params.piiTypes ?? [];
    const next = current.includes(type) ? current.filter(x => x !== type) : [...current, type];
    onParamChange({ parameters: { ...params, piiTypes: next } });
  };
  return (
    <div
      className={`p-3 rounded-xl border transition-colors ${
        bound ? `${styles.badgeBg} ${styles.accentBorder}` : `${styles.inputBg} ${styles.cardBorder}`
      }`}
    >
      <div className="flex items-start justify-between gap-3">
        <label className="flex items-start gap-2.5 min-w-0 cursor-pointer">
          <input
            type="checkbox"
            checked={bound}
            onChange={onToggleBind}
            className="mt-0.5 accent-blue-600 rounded shrink-0"
          />
          <span className="min-w-0">
            <span className={`block text-[11px] font-extrabold ${styles.cardText} truncate`}>{guardrail.name}</span>
            <span className={`block text-[9px] font-mono ${styles.cardTextMuted}`}>
              {guardrail.type} · {guardrail.id}
            </span>
          </span>
        </label>
        <div className="flex items-center gap-2 shrink-0">
          <select
            value={guardrail.severity}
            onChange={(e) => onParamChange({ severity: e.target.value as AIPGuardrail['severity'] })}
            aria-label={t('aiworkbench.agentEditor.severity')}
            className={`text-[9px] px-1.5 py-0.5 rounded border font-bold ${styles.inputBg} ${styles.inputBorder} ${styles.cardText}`}
          >
            <option value="block">{t('aiworkbench.chatbot.severityBlock')}</option>
            <option value="warn">{t('aiworkbench.chatbot.severityWarn')}</option>
            <option value="audit_only">{t('aiworkbench.chatbot.severityAudit')}</option>
          </select>
          <button
            type="button"
            role="switch"
            aria-checked={guardrail.isEnabled}
            onClick={onToggleEnabled}
            title={t('aiworkbench.agentEditor.enabledToggle')}
            className={`w-8 h-4.5 rounded-full p-0.5 transition-all cursor-pointer ${
              guardrail.isEnabled ? styles.accentBg : styles.inputBorder
            }`}
          >
            <span className={`block w-3.5 h-3.5 rounded-full ${styles.cardBg} transition-transform ${
              guardrail.isEnabled ? 'translate-x-3.5' : 'translate-x-0'
            }`} />
          </button>
        </div>
      </div>

      {guardrail.description && (
        <p className={`text-[10px] ${styles.cardTextMuted} leading-normal mt-1.5`}>{guardrail.description}</p>
      )}

      {guardrail.type === 'pii_redaction' && (
        <div className="mt-2 space-y-1">
          <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.piiTypes')}</span>
          <div className="flex flex-wrap gap-1">
            {PII_CANDIDATES.map(pt => {
              const on = (params.piiTypes ?? []).includes(pt);
              return (
                <button
                  type="button"
                  key={pt}
                  onClick={() => togglePii(pt)}
                  aria-pressed={on}
                  className={`px-1.5 py-0.5 rounded text-[9px] font-mono border transition-colors cursor-pointer ${
                    on ? `${styles.accentBg} text-white ${styles.accentBorder}` : `${styles.inputBg} ${styles.cardBorder} ${styles.cardTextMuted}`
                  }`}
                >
                  {pt}
                </button>
              );
            })}
          </div>
        </div>
      )}

      {(guardrail.type === 'hallucination_check' || guardrail.type === 'compliance_eval') && (
        <div className="mt-2 flex items-center gap-2">
          <span className={`text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.confidenceThreshold')}</span>
          <input
            type="number" min={0} max={1} step={0.05}
            value={params.confidenceThreshold ?? 0.8}
            onChange={(e) => onParamChange({ parameters: { ...params, confidenceThreshold: parseFloat(e.target.value) } })}
            className={`w-16 text-[9px] px-1.5 py-0.5 rounded border font-mono ${styles.inputBg} ${styles.inputBorder} ${styles.cardText}`}
          />
        </div>
      )}

      {guardrail.type === 'harm_filter' && (
        <div className="mt-2 flex items-center gap-2">
          <span className={`text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.toxicThreshold')}</span>
          <input
            type="number" min={0} max={1} step={0.05}
            value={params.toxicThreshold ?? 0.5}
            onChange={(e) => onParamChange({ parameters: { ...params, toxicThreshold: parseFloat(e.target.value) } })}
            className={`w-16 text-[9px] px-1.5 py-0.5 rounded border font-mono ${styles.inputBg} ${styles.inputBorder} ${styles.cardText}`}
          />
        </div>
      )}

      {guardrail.type === 'human_approval' && (
        <div className="mt-2 flex flex-wrap gap-1 items-center">
          <span className={`text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.requiredActions')}:</span>
          {(params.requiredActionIds ?? []).length > 0 ? (params.requiredActionIds ?? []).map(a => (
            <span key={a} className={`px-1.5 py-0.5 rounded text-[8px] font-mono ${styles.badgeBg} ${styles.accentText}`}>{a}</span>
          )) : (
            <span className={`text-[9px] italic ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.noneBound')}</span>
          )}
        </div>
      )}
    </div>
  );
}
