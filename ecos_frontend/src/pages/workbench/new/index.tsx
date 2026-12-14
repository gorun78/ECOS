/**
 * 新建场景四步向导（2026-12-11 批，route /workbench/new）。
 *
 * <p>步骤：基本信息 → 知识库（四类）→ 心智模型+参数 → 概览与上下文构建。
 * 创建时机（用户裁决）：第 1 步「下一步」即 POST 创建 DRAFT，后续步骤用真实 id
 * 增量 PUT definition；第 4 步可真实 prewarm。失败如实报错，不造本地 id。</p>
 *
 * <p>离开保护：HashRouter 无 useBlocker，取消按钮给确认（已创建草稿如实告知可续编），
 * 另挂 beforeunload 防误关页。</p>
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import { useMediaQuery } from '../../../hooks/useMediaQuery';
import { showToastGlobal } from '../../../components/common/Toast';
import logger from '../../../services/logger';
import WizardShell, { WIZARD_STEP_KEYS, type WizardStepKey } from './WizardShell';
import StepBasic from './StepBasic';
import StepKnowledge from './StepKnowledge';
import StepMentalModel from './StepMentalModel';
import StepOverview from './StepOverview';
import { createDraftScenario, useScenarioDraft, type ExecutorConfig } from './useScenarioDraft';
import type { BindingGroupKey } from '../[scenarioId]/definition/bindingOptions';

export default function NewScenarioWizard() {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const navigate = useNavigate();
  const { draft, draftRef, patch, saveDefinition } = useScenarioDraft();
  const isMobile = useMediaQuery('(max-width: 767px)');

  const [step, setStep] = useState(0);
  const [maxReached, setMaxReached] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [offline, setOffline] = useState(!navigator.onLine);
  const [permissionDenied, setPermissionDenied] = useState(false);
  const dirtyRef = useRef(false);

  useEffect(() => {
    const on = () => setOffline(false);
    const off = () => setOffline(true);
    window.addEventListener('online', on);
    window.addEventListener('offline', off);
    return () => {
      window.removeEventListener('online', on);
      window.removeEventListener('offline', off);
    };
  }, []);

  // 已创建草稿后离开页面提示（beforeunload 只在有真实草稿时挂）
  useEffect(() => {
    const handler = (e: BeforeUnloadEvent) => {
      if (draftRef.current.scenarioId) {
        e.preventDefault();
        e.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [draftRef]);

  const stepKey: WizardStepKey = WIZARD_STEP_KEYS[step];

  const errText = useCallback((e: unknown): string => {
    const err = e as { message?: string; traceId?: string; status?: number };
    const base = err?.message || String(e);
    if (err?.status === 403) setPermissionDenied(true);
    return err?.traceId ? `${base} (traceId: ${err.traceId})` : base;
  }, []);

  /** 第 1 步：创建 DRAFT（仅一次；重试复用同一表单值）。 */
  const ensureCreated = useCallback(async (): Promise<boolean> => {
    const d = draftRef.current;
    if (d.scenarioId) return true;
    if (!d.basic.name.trim()) {
      showToastGlobal('info', t('workspace.new.basic.nameRequired'));
      return false;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await createDraftScenario(d.basic);
      patch({ scenarioId: created.id, basicSaved: true });
      dirtyRef.current = true;
      return true;
    } catch (e) {
      logger.error('workbench-wizard-create', e);
      setError(t('workspace.new.err.create', { msg: errText(e) }));
      return false;
    } finally {
      setBusy(false);
    }
  }, [draftRef, patch, t, errText]);

  /** 第 2/3 步：保存定义（绑定全量 + contextConfig 增量）。 */
  const saveStep = useCallback(async (): Promise<boolean> => {
    setBusy(true);
    setError(null);
    try {
      await saveDefinition();
      dirtyRef.current = true;
      return true;
    } catch (e) {
      logger.error('workbench-wizard-save', e);
      setError(t('workspace.new.err.save', { msg: errText(e) }));
      return false;
    } finally {
      setBusy(false);
    }
  }, [saveDefinition, t, errText]);

  const next = useCallback(async () => {
    setPermissionDenied(false);
    if (step === 0) {
      const ok = await ensureCreated();
      if (!ok) return;
    } else if (step === 1) {
      if (!(await saveStep())) return;
      patch({ knowledgeSaved: true });
    } else if (step === 2) {
      if (!(await saveStep())) return;
      patch({ executorSaved: true });
    }
    const target = Math.min(step + 1, WIZARD_STEP_KEYS.length - 1);
    setStep(target);
    setMaxReached((m) => Math.max(m, target));
    setError(null);
  }, [step, ensureCreated, saveStep, patch]);

  const prev = useCallback(() => {
    setError(null);
    setStep((s) => Math.max(0, s - 1));
  }, []);

  const cancel = useCallback(() => {
    if (dirtyRef.current && draftRef.current.scenarioId) {
      const name = draftRef.current.basic.name;
      if (!window.confirm(t('workspace.new.leave.confirm', { name }))) return;
    }
    navigate('/workbench');
  }, [draftRef, navigate, t]);

  const onBindingsChange = useCallback((key: BindingGroupKey, values: string[]) => {
    patch({ bindings: { ...draftRef.current.bindings, [key]: values } });
  }, [patch, draftRef]);

  const onExecutorChange = useCallback((nextCfg: ExecutorConfig | null) => {
    patch({ executor: nextCfg });
  }, [patch]);

  const nextDisabled = useMemo(() => {
    if (step === 0) return !draft.basic.name.trim();
    if (step === 2) return !draft.executor?.code;
    return false;
  }, [step, draft.basic.name, draft.executor?.code]);

  return (
    <div className={styles.appBg}>
      {error && (
        <div className={`mx-4 mt-3 px-3 py-2 rounded border text-xs ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`} role="alert">
          {error}
        </div>
      )}
      <WizardShell
        stepIndex={step}
        maxReached={maxReached}
        offline={offline}
        permissionDenied={permissionDenied}
        busy={busy}
        nextDisabled={nextDisabled}
        nextLabelKey={step === WIZARD_STEP_KEYS.length - 1 ? 'workspace.new.finish' : 'workspace.new.next'}
        onJump={(i) => { setError(null); setStep(i); }}
        onPrev={prev}
        onNext={() => void next()}
        onCancel={cancel}
      >
        {stepKey === 'basic' && (
          <StepBasic
            value={draft.basic}
            disabled={busy}
            onChange={(nextB) => patch({ basic: nextB })}
          />
        )}
        {stepKey === 'knowledge' && draft.scenarioId && (
          <StepKnowledge
            scenarioId={draft.scenarioId}
            bindings={draft.bindings}
            disabled={busy}
            onChange={onBindingsChange}
          />
        )}
        {stepKey === 'model' && (
          <StepMentalModel
            value={draft.executor}
            disabled={busy}
            isMobile={isMobile}
            onChange={onExecutorChange}
          />
        )}
        {stepKey === 'review' && <StepOverview draft={draft} />}
      </WizardShell>
    </div>
  );
}
