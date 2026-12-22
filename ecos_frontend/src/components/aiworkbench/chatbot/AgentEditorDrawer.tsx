/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 *
 * AgentEditorDrawer — 智能体全屏编辑抽屉（2026-12-21 智能体界面重组）。
 *
 * 形态与数据工作台「数据管道」全屏一致：复用 pipeline-editor/useFullscreen 的
 * Portal + fixed inset-0 z-[100] + Esc 退出三件套（祖先 transform/overflow 会锁死
 * fixed 包含块，必须 Portal 到 body）。
 *
 * 布局：顶部工具栏（名称输入 + dirty 徽标 + 保存/取消）→ 左侧锚点导航 →
 * 右侧内容区（max-w-3xl 居中，分区统一 CollapsibleSection，可折叠）。
 *
 * 无假真理：所有字段初值取自 activeChatbot（metadata 单源），保存走真实
 * PUT /agent-mesh/agents/{id}（新建走 POST）；提示词/温度/护栏参数不再只留在本地 state。
 */
import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  X, Save, Bot, Sliders, Workflow, ShieldAlert,
  Layers, FunctionSquare, Settings2,
} from 'lucide-react';
import { FullscreenHost } from '../../../pages/data-workbench/pipeline-editor/useFullscreen';
import { useLanguage } from '../../LanguageContext';
import type { AIPAgent, AIPGuardrail, AIPModel } from '../../../types/aiworkbench';
import { fetchOntologyDataObjects, fetchActionTypes } from '../../../services/ontologyApi';
import { CollapsibleSection, GuardrailParamEditor, type Styles } from './AgentEditorSections';

interface BindingOption { id: string; label: string; desc: string; }

export type AgentDraft = {
  name: string;
  role: string;
  description: string;
  modelId: string;
  systemPrompt: string;
  temperature: number;
  topP: number;
  maxTokens: number;
  guardrailIds: string[];
  actionIds: string[];
  functionIds: string[];
  objectIds: string[];
};

/** 从 AIPAgent 提取草稿初值（温度等超参 metadata 未持久化时给基线默认，不外报为真值）。 */
export function draftFromAgent(a: AIPAgent): AgentDraft {
  return {
    name: a.name,
    role: a.role,
    description: a.description,
    modelId: a.modelId,
    systemPrompt: a.systemPrompt,
    temperature: a.temperature ?? 0.4,
    topP: a.topP ?? 0.9,
    maxTokens: a.maxTokens ?? 2048,
    guardrailIds: [...a.guardrailIds],
    actionIds: [...a.assignedTools.actionIds],
    functionIds: [...a.assignedTools.functionIds],
    objectIds: [...(a.ontologyBinding?.objects ?? [])],
  };
}

const SECTIONS = [
  { id: 'basic', icon: Bot, labelKey: 'aiworkbench.agentEditor.sectionBasic' },
  { id: 'prompt', icon: Sliders, labelKey: 'aiworkbench.agentEditor.sectionPrompt' },
  { id: 'binding', icon: Workflow, labelKey: 'aiworkbench.agentEditor.sectionBinding' },
  { id: 'guardrails', icon: ShieldAlert, labelKey: 'aiworkbench.agentEditor.sectionGuardrails' },
] as const;
type SectionId = typeof SECTIONS[number]['id'];

export function AgentEditorDrawer({
  open, creating, agent, models, guardrails, saving, onClose, onSave, onGuardrailParamChange, styles,
}: {
  open: boolean;
  creating: boolean;
  agent: AIPAgent | null;
  models: AIPModel[];
  guardrails: AIPGuardrail[];
  saving: boolean;
  onClose: () => void;
  onSave: (draft: AgentDraft) => void;
  onGuardrailParamChange: (g: AIPGuardrail) => void;
  styles: Styles;
}) {
  const { t } = useLanguage();
  const [draft, setDraft] = useState<AgentDraft | null>(null);
  const [initial, setInitial] = useState<string>('');
  const [activeSection, setActiveSection] = useState<SectionId>('basic');
  const [openSections, setOpenSections] = useState<Record<string, boolean>>({
    basic: true, prompt: true, objects: true, actions: true, functions: false,
  });
  const [objects, setObjects] = useState<BindingOption[] | null>(null);
  const [actions, setActions] = useState<BindingOption[] | null>(null);
  const [bindError, setBindError] = useState<string | null>(null);

  // 打开时以当前智能体为初值（创建态给空白草稿）；关闭时清空本地草稿
  useEffect(() => {
    if (!open) { setDraft(null); return; }
    const d = agent ? draftFromAgent(agent) : {
      name: '', role: t('aiworkbench.chatbot.defaultRole'), description: '',
      modelId: models[0]?.id ?? '', systemPrompt: t('aiworkbench.chatbot.defaultPrompt'),
      temperature: 0.4, topP: 0.9, maxTokens: 2048,
      guardrailIds: [] as string[], actionIds: [] as string[], functionIds: [] as string[], objectIds: [] as string[],
    };
    setDraft(d);
    setInitial(JSON.stringify(d));
    setActiveSection('basic');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, agent?.id]);

  // 绑定候选：复用真实端点；失败如实显示，不造演示清单
  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setObjects(null); setActions(null); setBindError(null);
    fetchOntologyDataObjects()
      .then((rows: unknown[]) => {
        if (cancelled) return;
        setObjects((Array.isArray(rows) ? rows : [])
          .filter((r: Record<string, unknown>) => r && (r.code || r.id))
          .map((r: Record<string, unknown>) => ({
            id: String(r.code || r.id), label: String(r.name || r.code || r.id),
            desc: String(r.description || r.entityType || ''),
          })));
      })
      .catch((e: unknown) => { if (!cancelled) setObjects([]); });
    fetchActionTypes()
      .then((rows) => {
        if (cancelled) return;
        setActions((Array.isArray(rows) ? rows : [])
          .filter((r) => r && r.id)
          .map((r) => ({ id: String(r.id), label: String(r.displayName || r.id), desc: String(r.description || '') })));
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        setActions([]);
        setBindError(e instanceof Error && e.message ? e.message : String(e));
      });
    return () => { cancelled = true; };
  }, [open]);

  const dirty = useMemo(() => !!draft && JSON.stringify(draft) !== initial, [draft, initial]);

  const close = () => {
    if (dirty && !window.confirm(t('aiworkbench.agentEditor.discardConfirm'))) return;
    onClose();
  };
  // Esc 关闭走带脏确认的 close（useFullscreen 自带 Esc 无确认，故本组件直接用 FullscreenHost）
  const closeRef = useRef(close);
  closeRef.current = close;
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') closeRef.current(); };
    window.addEventListener('keydown', onKey);
    const prev = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKey);
      document.body.style.overflow = prev;
    };
  }, [open]);

  const patch = (p: Partial<AgentDraft>) => setDraft(prev => prev ? { ...prev, ...p } : prev);
  const toggleIn = (list: string[], id: string) => list.includes(id) ? list.filter(x => x !== id) : [...list, id];
  const toggleSection = (id: string) => setOpenSections(prev => ({ ...prev, [id]: !prev[id] }));

  if (!open || !draft) return null;

  const sectionJump = (id: SectionId) => {
    setActiveSection(id);
    document.getElementById(`agent-editor-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  const guardrailParamPatch = (gr: AIPGuardrail, p: Partial<AIPGuardrail>) =>
    onGuardrailParamChange({ ...gr, ...p });

  return (
    <FullscreenHost fullscreen className={`flex flex-col ${styles.appBg} ${styles.appText} text-xs`}>
      {/* 顶部工具栏：标题输入 + dirty 徽标 + 取消/保存 */}
      <header className={`flex items-center justify-between gap-3 px-4 py-2 border-b shrink-0 ${styles.cardBg} ${styles.cardBorder}`}>
        <div className="flex items-center gap-2 min-w-0">
          <button type="button" onClick={close} title={t('aiworkbench.agentEditor.cancel')}
            className={`p-1.5 rounded-lg border ${styles.cardBorder} ${styles.inputBg} ${styles.cardTextMuted} cursor-pointer`}>
            <X size={14} />
          </button>
          <span className={`px-1.5 py-0.5 rounded text-[9px] font-extrabold uppercase shrink-0 ${
            creating ? `${styles.successBg} ${styles.successText}` : `${styles.badgeBg} ${styles.accentText}`
          }`}>
            {creating ? t('aiworkbench.agentEditor.createBadge') : t('aiworkbench.agentEditor.editBadge')}
          </span>
          <input
            value={draft.name}
            onChange={(e) => patch({ name: e.target.value })}
            placeholder={t('aiworkbench.chatbot.namePlaceholder')}
            aria-label={t('aiworkbench.chatbot.modalName')}
            className={`w-56 px-2 py-1 rounded-lg text-[11px] font-bold border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`}
          />
          {dirty && (
            <span className={`px-1.5 py-0.5 rounded text-[9px] font-bold ${styles.warningText} ${styles.inputBg}`} role="status">
              {t('aiworkbench.agentEditor.dirtyBadge')}
            </span>
          )}
        </div>
        <div className="flex items-center gap-1.5 shrink-0">
          <button type="button" onClick={close}
            className={`px-3 py-1.5 rounded-lg border text-[11px] font-bold ${styles.cardBorder} ${styles.inputBg} ${styles.cardTextMuted} cursor-pointer`}>
            {t('aiworkbench.agentEditor.cancel')}
          </button>
          <button type="button"
            onClick={() => onSave(draft)}
            disabled={saving || !draft.name.trim()}
            className={`px-3.5 py-1.5 rounded-lg text-[11px] font-bold flex items-center gap-1.5 ${
              saving || !draft.name.trim()
                ? `${styles.inputBg} ${styles.cardTextMuted} cursor-not-allowed opacity-60`
                : `${styles.accentBg} text-white cursor-pointer`
            }`}>
            <Save size={12} />
            <span>{saving ? t('aiworkbench.agentEditor.saving') : t('aiworkbench.agentEditor.save')}</span>
          </button>
        </div>
      </header>

      <div className="flex-1 flex overflow-hidden">
        {/* 左侧锚点导航 */}
        <nav className={`w-44 shrink-0 border-r ${styles.cardBorder} ${styles.cardBg} py-3 px-2 space-y-0.5`}
          aria-label={t('aiworkbench.agentEditor.navTitle')}>
          {SECTIONS.map(s => {
            const Icon = s.icon;
            const on = activeSection === s.id;
            return (
              <button type="button" key={s.id} onClick={() => sectionJump(s.id)}
                className={`w-full flex items-center gap-2 px-2 py-1.5 rounded-lg text-[11px] font-bold cursor-pointer transition-colors ${
                  on ? `${styles.badgeBg} ${styles.accentText}` : `${styles.cardTextMuted} ${styles.accentHover}`
                }`}>
                <Icon size={12} />
                <span>{t(s.labelKey)}</span>
              </button>
            );
          })}
        </nav>

        {/* 右侧内容区 */}
        <div className="flex-1 overflow-y-auto">
          <div className="max-w-3xl mx-auto p-4 space-y-3">

            {/* 1. 基本信息 */}
            <div id="agent-editor-basic">
              <CollapsibleSection title={t('aiworkbench.agentEditor.sectionBasic')} icon={Bot}
                open={openSections.basic} onToggle={() => toggleSection('basic')} styles={styles}>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-2">
                  <label className="space-y-1 col-span-2 md:col-span-1">
                    <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.chatbot.modalName')}</span>
                    <input value={draft.name} onChange={(e) => patch({ name: e.target.value })}
                      placeholder={t('aiworkbench.chatbot.namePlaceholder')}
                      className={`w-full px-2.5 py-1.5 rounded-lg text-[11px] border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`} />
                  </label>
                  <label className="space-y-1 col-span-2 md:col-span-1">
                    <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.chatbot.modalRole')}</span>
                    <input value={draft.role} onChange={(e) => patch({ role: e.target.value })}
                      className={`w-full px-2.5 py-1.5 rounded-lg text-[11px] border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`} />
                  </label>
                  <label className="space-y-1 col-span-2">
                    <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.description')}</span>
                    <textarea value={draft.description} onChange={(e) => patch({ description: e.target.value })} rows={2}
                      placeholder={t('aiworkbench.chatbot.modalDesc')}
                      className={`w-full px-2.5 py-1.5 rounded-lg text-[11px] resize-none border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`} />
                  </label>
                  <label className="space-y-1 col-span-2">
                    <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.chatbot.modalModel')}</span>
                    <select value={draft.modelId} onChange={(e) => patch({ modelId: e.target.value })}
                      className={`w-full px-2.5 py-1.5 rounded-lg text-[11px] border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`}>
                      {!models.some(m => m.id === draft.modelId) && draft.modelId && (
                        <option value={draft.modelId}>{draft.modelId}</option>
                      )}
                      {models.map(m => <option key={m.id} value={m.id}>{m.displayName || m.name || m.id}</option>)}
                    </select>
                  </label>
                </div>
              </CollapsibleSection>
            </div>

            {/* 2. 提示词与生成参数 */}
            <div id="agent-editor-prompt">
              <CollapsibleSection title={t('aiworkbench.agentEditor.sectionPrompt')} icon={Settings2}
                open={openSections.prompt} onToggle={() => toggleSection('prompt')} styles={styles}>
                <div className="space-y-3 pt-2">
                  <div className="space-y-1">
                    <span className={`block text-[9px] font-bold ${styles.cardTextMuted}`}>{t('aiworkbench.chatbot.systemInstructions')}</span>
                    <textarea value={draft.systemPrompt} onChange={(e) => patch({ systemPrompt: e.target.value })}
                      placeholder={t('aiworkbench.chatbot.promptPlaceholder')}
                      className={`w-full h-56 p-3 rounded-xl text-[11px] font-mono leading-relaxed border ${styles.inputBg} ${styles.inputBorder} ${styles.cardText} outline-none`} />
                  </div>
                  <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                    {[
                      { label: t('aiworkbench.chatbot.temperature'), v: draft.temperature, min: 0, max: 1, step: 0.05, set: (n: number) => patch({ temperature: n }) },
                      { label: t('aiworkbench.chatbot.topP'), v: draft.topP, min: 0, max: 1, step: 0.05, set: (n: number) => patch({ topP: n }) },
                      { label: t('aiworkbench.chatbot.maxTokens'), v: draft.maxTokens, min: 256, max: 8192, step: 256, set: (n: number) => patch({ maxTokens: n }) },
                    ].map(s => (
                      <label key={s.label} className="space-y-1">
                        <span className={`flex justify-between text-[9px] font-bold ${styles.cardTextMuted}`}>
                          <span>{s.label}</span>
                          <span className={`font-mono ${styles.accentText}`}>{s.v}</span>
                        </span>
                        <input type="range" min={s.min} max={s.max} step={s.step} value={s.v}
                          aria-label={s.label}
                          onChange={(e) => s.set(parseFloat(e.target.value))}
                          className={`w-full h-1 rounded-lg cursor-pointer ${styles.inputBg}`} />
                      </label>
                    ))}
                  </div>
                </div>
              </CollapsibleSection>
            </div>

            {/* 3. 本体/动作/函数绑定（三段独立折叠，函数默认收起） */}
            <div id="agent-editor-binding" className="space-y-3">
              <CollapsibleSection title={t('aiworkbench.agentEditor.sectionObjects')} icon={Layers}
                count={draft.objectIds.length} open={openSections.objects} onToggle={() => toggleSection('objects')} styles={styles}>
                {objects === null ? (
                  <p className={`text-[9px] italic ${styles.cardTextMuted} pt-2`}>{t('aiworkbench.chatbot.bindingLoading')}</p>
                ) : objects.length === 0 ? (
                  <p className={`text-[9px] italic ${styles.cardTextMuted} pt-2`}>{t('aiworkbench.chatbot.bindingObjectsEmpty')}</p>
                ) : (
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-2 pt-2">
                    {objects.map(o => {
                      const on = draft.objectIds.includes(o.id);
                      return (
                        <label key={o.id} className={`p-2 rounded-lg border cursor-pointer flex items-start gap-2 ${
                          on ? `${styles.badgeBg} ${styles.accentBorder}` : `${styles.inputBg} ${styles.cardBorder}`
                        }`}>
                          <input type="checkbox" checked={on} onChange={() => patch({ objectIds: toggleIn(draft.objectIds, o.id) })}
                            className="mt-0.5 accent-blue-600 rounded" />
                          <span className="min-w-0">
                            <span className={`block text-[10px] font-bold ${styles.cardText} truncate`}>{o.label}</span>
                            <span className={`block text-[8px] font-mono ${styles.cardTextMuted}`}>{o.id}</span>
                          </span>
                        </label>
                      );
                    })}
                  </div>
                )}
              </CollapsibleSection>

              <CollapsibleSection title={t('aiworkbench.agentEditor.sectionActions')} icon={Workflow}
                count={draft.actionIds.length} open={openSections.actions} onToggle={() => toggleSection('actions')} styles={styles}>
                {bindError && <p className={`text-[9px] ${styles.dangerText} pt-2`}>{t('aiworkbench.chatbot.bindingLoadFailed').replace('{message}', bindError)}</p>}
                {actions === null ? (
                  <p className={`text-[9px] italic ${styles.cardTextMuted} pt-2`}>{t('aiworkbench.chatbot.bindingLoading')}</p>
                ) : actions.length === 0 ? (
                  <p className={`text-[9px] italic ${styles.cardTextMuted} pt-2`}>{t('aiworkbench.chatbot.bindingActionsEmpty')}</p>
                ) : (
                  <div className="space-y-1.5 pt-2">
                    {actions.map(a => {
                      const on = draft.actionIds.includes(a.id);
                      return (
                        <label key={a.id} className={`p-2 rounded-lg border cursor-pointer flex items-start gap-2 ${
                          on ? `${styles.badgeBg} ${styles.accentBorder}` : `${styles.inputBg} ${styles.cardBorder}`
                        }`}>
                          <input type="checkbox" checked={on} onChange={() => patch({ actionIds: toggleIn(draft.actionIds, a.id) })}
                            className="mt-0.5 accent-indigo-600 rounded" />
                          <span className="min-w-0 flex-1">
                            <span className={`flex items-center justify-between gap-2 text-[10px] font-bold ${styles.cardText}`}>
                              <span className="truncate">{a.label}</span>
                              <span className={`text-[8px] font-mono ${styles.cardTextMuted} shrink-0`}>{a.id}</span>
                            </span>
                            {a.desc && <span className={`block text-[9px] ${styles.cardTextMuted} mt-0.5 line-clamp-1`}>{a.desc}</span>}
                          </span>
                        </label>
                      );
                    })}
                  </div>
                )}
              </CollapsibleSection>

              <CollapsibleSection title={t('aiworkbench.chatbot.ontologyBoundFunctions').replace('{count}', String(draft.functionIds.length))}
                icon={FunctionSquare} count={draft.functionIds.length}
                open={openSections.functions} onToggle={() => toggleSection('functions')} styles={styles}>
                <div className="pt-2 space-y-1.5">
                  {draft.functionIds.length > 0 ? (
                    <div className="flex flex-wrap gap-1.5">
                      {draft.functionIds.map(id => (
                        <button type="button" key={id}
                          onClick={() => patch({ functionIds: toggleIn(draft.functionIds, id) })}
                          title={t('aiworkbench.chatbot.bindingUnbindHint')}
                          className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[9px] font-mono border cursor-pointer ${styles.inputBg} ${styles.cardBorder} ${styles.cardTextMuted}`}>
                          <span>{id}</span><X size={9} />
                        </button>
                      ))}
                    </div>
                  ) : (
                    <p className={`text-[9px] italic ${styles.cardTextMuted}`}>{t('aiworkbench.chatbot.bindingFunctionsEmpty')}</p>
                  )}
                  <p className={`text-[9px] ${styles.cardTextMuted} leading-normal`}>{t('aiworkbench.chatbot.bindingFunctionsNote')}</p>
                </div>
              </CollapsibleSection>
            </div>

            {/* 4. 护栏：绑定 + 就地参数编辑 */}
            <div id="agent-editor-guardrails">
              <CollapsibleSection title={t('aiworkbench.agentEditor.sectionGuardrails')} icon={ShieldAlert}
                count={draft.guardrailIds.length} open={openSections.guardrails ?? true}
                onToggle={() => toggleSection('guardrails')} styles={styles}>
                <div className={`mt-2 mb-3 p-2.5 rounded-lg border ${styles.accentBorder} ${styles.badgeBg} flex items-start gap-2`}>
                  <ShieldAlert size={13} className={`shrink-0 mt-0.5 ${styles.accentText}`} />
                  <p className={`text-[10px] leading-relaxed ${styles.cardText}`}>
                    {t('aiworkbench.agentEditor.guardrailHint')}
                  </p>
                </div>
                {guardrails.length === 0 ? (
                  <p className={`text-[9px] italic ${styles.cardTextMuted}`}>{t('aiworkbench.agentEditor.noGuardrails')}</p>
                ) : (
                  <div className="space-y-2">
                    {guardrails.map(gr => (
                      <GuardrailParamEditor key={gr.id} guardrail={gr}
                        bound={draft.guardrailIds.includes(gr.id)}
                        onToggleBind={() => patch({ guardrailIds: toggleIn(draft.guardrailIds, gr.id) })}
                        onParamChange={(p) => guardrailParamPatch(gr, p)}
                        onToggleEnabled={() => guardrailParamPatch(gr, { isEnabled: !gr.isEnabled })}
                        styles={styles} t={t} />
                    ))}
                  </div>
                )}
              </CollapsibleSection>
            </div>

          </div>
        </div>
      </div>
    </FullscreenHost>
  );
}
