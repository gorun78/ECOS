/**
 * 场景定义页 — 四步向导（2026-12-12 批，替代「三区连续滚动 + 粘性锚点」老形态）。
 *
 * <p>步骤与新建向导一致：基本信息 → 知识库 → 心智模型(逻辑编排)+输入参数 → 概览与发布。
 * 差异只在数据来源：场景已存在，从 GET definition 回填，保存走 PUT；「下一步」即静默落盘，
 * 任何一步底栏也可显式「保存」（正式演练 E2E 依赖 exact=保存 按钮常驻）。</p>
 *
 * <p>口径（用户裁决）：数据集/编排/智能体不再提供编辑入口（已存值全量回传不清空）；
 * 保存/发布常驻底栏，发布按钮仅第 4 步出现且文案「发布定义」不变；第 1 步承接
 * 描述与成功标准字段。就绪清单仅名称阻断（后端发布不硬拦其余项）。</p>
 */
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { GitBranch, Save, Send } from 'lucide-react';
import { useLanguage } from '../../../../components/LanguageContext';
import { useTheme } from '../../../../components/ThemeContext';
import { useMediaQuery } from '../../../../hooks/useMediaQuery';
import type { DefinitionVO } from '../../../../services/scenarioDefinitionClient';
import WizardShell, { WIZARD_STEP_KEYS } from '../../new/WizardShell';
import StepBasic from '../../new/StepBasic';
import StepKnowledge from '../../new/StepKnowledge';
import StepMentalModel from '../../new/StepMentalModel';
import StepPublish from './StepPublish';
import { useDefinitionWizard } from './useDefinitionWizard';
import type { ExecutorConfig } from '../../new/useScenarioDraft';
import type { BindingGroupKey } from './bindingOptions';

interface Props {
  scenarioId: string;
  definition: DefinitionVO | null;
  onSaved: (d: DefinitionVO) => void;
  onPublished: (d: DefinitionVO) => void;
}

export default function DefinitionTab({ scenarioId, definition, onSaved, onPublished }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const isMobile = useMediaQuery('(max-width: 767px)');

  const {
    draft, draftRef, patch, save, publish,
    saving, publishing, dirty, error, clearError, readiness, publishReady,
  } = useDefinitionWizard(scenarioId, definition, onSaved, onPublished);

  const [step, setStep] = useState(0);
  const [maxReached, setMaxReached] = useState(0);
  const [busy, setBusy] = useState(false);
  const [offline, setOffline] = useState(!navigator.onLine);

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

  // 有未保存改动时离开提示（HashRouter 无 useBlocker，只能 beforeunload + 页面内提示）
  useEffect(() => {
    const handler = (e: BeforeUnloadEvent) => {
      if (dirty) {
        e.preventDefault();
        e.returnValue = '';
      }
    };
    window.addEventListener('beforeunload', handler);
    return () => window.removeEventListener('beforeunload', handler);
  }, [dirty]);

  const stepKey = WIZARD_STEP_KEYS[step];

  /** 下一步：先落盘（静默 PUT），成功再推进；失败留在原步由错误横幅如实透出。 */
  const next = useCallback(async () => {
    clearError();
    // 第 1 步强制名称非空（仅前端即时校验；成功标准/绑定不拦，保留发布 200 语义）
    if (step === 0 && !draftRef.current.basic.name.trim()) return;
    if (!draftRef.current.scenarioId) return;
    setBusy(true);
    try {
      const ok = await save();
      if (!ok) return;
      const target = Math.min(step + 1, WIZARD_STEP_KEYS.length - 1);
      setStep(target);
      setMaxReached((m) => Math.max(m, target));
    } finally {
      setBusy(false);
    }
  }, [step, save, clearError, draftRef]);

  const prev = useCallback(() => {
    clearError();
    setStep((s) => Math.max(0, s - 1));
  }, [clearError]);

  const onBindingsChange = useCallback((key: BindingGroupKey, values: string[]) => {
    patch({ bindings: { ...draftRef.current.bindings, [key]: values } });
  }, [patch, draftRef]);

  const onExecutorChange = useCallback((nextCfg: ExecutorConfig | null) => {
    patch({ executor: nextCfg });
  }, [patch]);

  const nextDisabled = useMemo(() => {
    if (step === 0) return !draft.basic.name.trim();
    return false;
  }, [step, draft.basic.name]);

  const isLast = step === WIZARD_STEP_KEYS.length - 1;

  const footerExtra = (
    <>
      <button
        type="button"
        onClick={() => void save()}
        disabled={saving || publishing || busy || !draft.scenarioId}
        className={`inline-flex items-center gap-1 text-xs font-semibold px-3 py-1.5 rounded border cursor-pointer disabled:opacity-60 ${styles.cardBg} ${styles.cardText} ${styles.cardBorder}`}
      >
        {saving ? <span className="inline-block w-3 h-3 border-2 border-current border-t-transparent rounded-full animate-spin" /> : <Save size={12} />}
        {t('workspace.def.save')}
      </button>
      {isLast && (
        <button
          type="button"
          onClick={() => void publish()}
          disabled={publishing || saving || busy || !publishReady || !draft.scenarioId}
          className={`inline-flex items-center gap-1 text-xs font-bold px-3 py-1.5 rounded cursor-pointer disabled:opacity-60 ${styles.accentBg} ${styles.accentSolidText}`}
        >
          {publishing ? <span className="inline-block w-3 h-3 border-2 border-current border-t-transparent rounded-full animate-spin" /> : <Send size={12} />}
          {t('workspace.def.publish')}
        </button>
      )}
    </>
  );

  return (
    <div className="space-y-2">
      {/* 数据未就绪：仍渲染标题骨架（route-registry 契约要求「场景定义」可见） */}
      {!definition && (
        <div className={`mx-1 px-3 py-2 rounded border text-xs ${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`}>
          {t('workspace.defwiz.loading')}
        </div>
      )}
      {error && (
        <div className={`mx-1 px-3 py-2 rounded border text-xs ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`} role="alert">
          {error}
        </div>
      )}

      <WizardShell
        stepIndex={step}
        maxReached={maxReached}
        offline={offline}
        permissionDenied={false}
        busy={busy || saving || publishing}
        nextDisabled={nextDisabled || !draft.scenarioId}
        titleKey="workspace.def.title"
        showCancel={false}
        footerExtra={footerExtra}
        onJump={(i) => { clearError(); setStep(i); }}
        onPrev={prev}
        onNext={() => void next()}
        onCancel={() => undefined}
      >
        {stepKey === 'basic' && (
          <StepBasic
            value={draft.basic}
            disabled={busy || saving}
            showExtended
            onChange={(nextB) => patch({ basic: nextB })}
          />
        )}
        {stepKey === 'knowledge' && (
          <StepKnowledge
            scenarioId={draft.scenarioId ?? scenarioId}
            bindings={draft.bindings}
            disabled={busy || saving}
            onChange={onBindingsChange}
          />
        )}
        {stepKey === 'model' && (
          <StepMentalModel
            value={draft.executor}
            disabled={busy || saving}
            isMobile={isMobile}
            onChange={onExecutorChange}
          />
        )}
        {stepKey === 'review' && (
          <StepPublish
            scenarioId={draft.scenarioId ?? scenarioId}
            definition={definition}
            draft={draft}
            readiness={readiness}
          />
        )}
      </WizardShell>

      {/* 旧页保留的版本区锚点语义（可被外部深链使用；内容已并入第 4 步） */}
      <span id="def-zone-publish" className="hidden" aria-hidden="true"><GitBranch size={0} /></span>
    </div>
  );
}
