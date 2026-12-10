/**
 * ContextLifecyclePanel — 场景上下文生命周期面板（2026-12-09 场景上下文方案批次 E）。
 *
 * <p>挂在定义页/复盘页：展示上下文四组来源（本体 / 非图谱知识 / 规则 / 认知），
 * 提供「运行前预加载」（写缓存，提升运行速度）与「解析当前上下文」（缓存→快照→现场三级）。
 * 数据全部来自服务端真实返回，不伪造 digest 或可用态。</p>
 */
import React, { useCallback, useState } from 'react';
import { Boxes, Brain, Loader2, RefreshCw, ShieldCheck, Sparkles, Zap } from 'lucide-react';
import { useLanguage } from '../../../../components/LanguageContext';
import { useTheme } from '../../../../components/ThemeContext';
import logger from '../../../../services/logger';
import {
  prewarmScenarioContext,
  resolveScenarioContext,
  type ContextResolveVO,
} from '../../../../services/scenarioContextClient';

interface Props {
  scenarioId: string;
  /** 只读模式（复盘页）：不显示预加载按钮，仅展示解析结果 */
  readOnly?: boolean;
}

type Phase =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'done'; data: ContextResolveVO }
  | { kind: 'error'; message: string };

/** 上下文四组来源（用户要求 ②：本体 / 非图谱知识 / 规则 / 认知） */
const GROUPS = [
  { key: 'ont', icon: Boxes, labelKey: 'workspace.ctx.group.ontology' },
  { key: 'kb', icon: ShieldCheck, labelKey: 'workspace.ctx.group.knowledge' },
  { key: 'rule', icon: Sparkles, labelKey: 'workspace.ctx.group.rule' },
  { key: 'cog', icon: Brain, labelKey: 'workspace.ctx.group.cognitive' },
] as const;

export default function ContextLifecyclePanel({ scenarioId, readOnly = false }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' });
  const [prewarming, setPrewarming] = useState(false);
  const [prewarmMsg, setPrewarmMsg] = useState<string | null>(null);

  const resolve = useCallback(async (): Promise<void> => {
    setPhase({ kind: 'loading' });
    try {
      const data = await resolveScenarioContext(scenarioId);
      setPhase({ kind: 'done', data });
    } catch (e) {
      logger.error('scenario-context-resolve', e);
      setPhase({ kind: 'error', message: e instanceof Error ? e.message : String(e) });
    }
  }, [scenarioId]);

  const prewarm = useCallback(async (): Promise<void> => {
    setPrewarming(true);
    setPrewarmMsg(null);
    try {
      const r = await prewarmScenarioContext(scenarioId);
      setPrewarmMsg(t('workspace.ctx.prewarm.done', {
        digest: r.contextDigest.slice(0, 19),
        hit: r.cacheHitBefore ? t('workspace.ctx.prewarm.hit') : t('workspace.ctx.prewarm.miss'),
      }));
      await resolve();
    } catch (e) {
      logger.error('scenario-context-prewarm', e);
      setPrewarmMsg(t('workspace.ctx.prewarm.failed', { msg: e instanceof Error ? e.message : String(e) }));
    } finally {
      setPrewarming(false);
    }
  }, [scenarioId, resolve, t]);

  const data = phase.kind === 'done' ? phase.data : null;

  return (
    <section className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4 space-y-3`} data-testid="context-lifecycle-panel">
      <div className="flex items-center gap-2 flex-wrap">
        <h2 className={`text-xs font-bold uppercase ${styles.cardTextMuted} flex items-center gap-1.5`}>
          <Zap size={12} />
          {t('workspace.ctx.panel.title')}
        </h2>
        <div className="ml-auto flex items-center gap-1.5">
          {!readOnly && (
            <button
              type="button"
              onClick={() => void prewarm()}
              disabled={prewarming}
              className={`inline-flex items-center gap-1 text-xs font-bold px-2.5 py-1 rounded border cursor-pointer disabled:opacity-50 ${styles.accentBg} ${styles.accentSolidText} ${styles.accentBorder}`}
            >
              {prewarming ? <Loader2 size={11} className="animate-spin" /> : <Zap size={11} />}
              {t('workspace.ctx.prewarm')}
            </button>
          )}
          <button
            type="button"
            onClick={() => void resolve()}
            disabled={phase.kind === 'loading'}
            className={`inline-flex items-center gap-1 text-xs font-bold px-2.5 py-1 rounded border cursor-pointer disabled:opacity-50 ${styles.cardBg} ${styles.cardTextMuted} ${styles.cardBorder}`}
          >
            {phase.kind === 'loading' ? <Loader2 size={11} className="animate-spin" /> : <RefreshCw size={11} />}
            {t('workspace.ctx.resolve')}
          </button>
        </div>
      </div>

      {/* 四组来源说明（静态事实，不依赖请求） */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-2">
        {GROUPS.map(({ key, icon: Icon, labelKey }) => (
          <div key={key} className={`flex items-center gap-1.5 rounded border px-2 py-1.5 ${styles.cardBorder}`}>
            <Icon size={11} className={styles.accentText} />
            <span className={`text-[11px] ${styles.cardText}`}>{t(labelKey)}</span>
          </div>
        ))}
      </div>

      {prewarmMsg && <p className={`text-[11px] ${styles.cardTextMuted}`}>{prewarmMsg}</p>}

      {phase.kind === 'error' && (
        <p className={`text-[11px] ${styles.dangerText}`}>{t('workspace.ctx.resolve.failed', { msg: phase.message })}</p>
      )}

      {data && (
        <div className="flex items-center gap-3 flex-wrap text-[11px]">
          <span className={`font-mono ${styles.cardTextMuted}`}>
            {t('workspace.ctx.digest')}: {data.contextDigest ? data.contextDigest.slice(0, 23) + '…' : '—'}
          </span>
          <span className={`px-1.5 py-0.5 rounded border font-mono text-[10px] ${
            data.available
              ? `${styles.successBg} ${styles.successText} ${styles.successBorder}`
              : `${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`
          }`}>
            {data.resolvedFrom}
          </span>
          <span className={`font-mono ${styles.cardTextMuted}`}>
            {t('workspace.ctx.defver')}: v{data.definitionVersion}
          </span>
        </div>
      )}
    </section>
  );
}
