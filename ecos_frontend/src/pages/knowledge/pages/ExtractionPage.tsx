/**
 * ExtractionPage — 知识图谱「抽取与同步」段（2026-12-18 重组；2026-12-18 UI 优化批重写）。
 *
 * 布局：单卡「结构化抽取」+ 单卡「文档接入」。
 *   结构化抽取（真实绑定）：
 *     - 抽取范围 select ← GET /api/v1/ecos/ontologies（选中值作为 ontologyId 下发执行）
 *     - 「预演」(dryRun=true 同步报告) / 「执行」(dryRun=false 经 runtime-task 异步)
 *     - 执行后轮询 GET /extract/structured/status/{taskId}，终态可跳任务中心
 *   文档接入：上传即走 docs/ingest（解析→分块→向量化），轮询真实状态。
 *
 * 删去的假控件（死控件禁令 §五.6）：目标 checkbox（后端无参数）、映射契约下拉
 * （映射为对象级、执行端点为本体级 ontologyId，选中值从未下发）、能力 badge 陈列。
 *
 * 主题 §4.1：0 硬编码色值；i18n §4.3：0 硬编码中文；组件 ≤800 行。
 */
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { KNOWLEDGE_BASE } from '../../../api/knowledgeClient';
import {
  AlertCircle, Check, ExternalLink, FileUp, Loader2, Play, Send, Sparkles,
} from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import { apiFetchData } from '../../../api';
import { knowledgeApi } from '../services/knowledgeApi';
import { triggerStructuredExtract } from '../services/extract';
import { fetchOntologies } from '../../../services/ontology/ontologyModelApi';

/** 本体条目（GET /api/v1/ecos/ontologies 子集） */
interface OntologyOption {
  id: string;
  code?: string;
  name?: string;
  status?: string;
}

/** 任务中心深链（App 路由 engine-tasks，语义任务中心） */
const TASK_CENTER_HASH = '#/engine-tasks';

export default function ExtractionPage() {
  const { styles } = useTheme();
  const { t } = useLanguage();

  // ── 结构化抽取 ──
  const [ontologies, setOntologies] = useState<OntologyOption[]>([]);
  const [ontologiesLoading, setOntologiesLoading] = useState<boolean>(true);
  const [ontologiesError, setOntologiesError] = useState<string | null>(null);
  const [selectedOntologyId, setSelectedOntologyId] = useState<string>('');

  const [previewing, setPreviewing] = useState<boolean>(false);
  const [executing, setExecuting] = useState<boolean>(false);
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null);
  /** 异步执行任务进度（真实轮询；终态追加任务中心入口） */
  const [task, setTask] = useState<{ taskId: string; status: string; progress: number; error?: string } | null>(null);

  // ── 文档接入 ──
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [docPhase, setDocPhase] = useState<'idle' | 'uploading' | 'queued' | 'done' | 'failed'>('idle');
  const [docProgress, setDocProgress] = useState<number>(0);
  const [docFileName, setDocFileName] = useState<string>('');
  const [docError, setDocError] = useState<string | null>(null);

  const mountedRef = useRef<boolean>(true);
  const pollRef = useRef<number | null>(null);

  /** 拉本体列表（执行绑定的真实数据源） */
  const loadOntologies = useCallback(async () => {
    setOntologiesLoading(true);
    setOntologiesError(null);
    try {
      const data = await fetchOntologies();
      const list: OntologyOption[] = Array.isArray(data)
        ? data.filter((o) => o && o.id).map((o) => ({ id: o.id, code: o.code, name: o.name, status: o.status }))
        : [];
      setOntologies(list);
      setSelectedOntologyId((prev) => prev || (list[0]?.id ?? ''));
    } catch (e) {
      setOntologies([]);
      setOntologiesError(e instanceof Error ? e.message : String(e));
    } finally {
      setOntologiesLoading(false);
    }
  }, []);

  useEffect(() => { void loadOntologies(); }, [loadOntologies]);

  /** 轮询异步抽取任务（真实状态；非终态不谎报完成） */
  const pollTask = useCallback((taskId: string) => {
    const INTERVAL_MS = 3000;
    const MAX_ATTEMPTS = 40;
    let attempts = 0;
    const tick = async () => {
      if (!mountedRef.current) return;
      attempts += 1;
      try {
        const st = await apiFetchData<{ status?: string; progress?: number; errorMessage?: string }>(
          `${KNOWLEDGE_BASE}/extract/structured/status/${encodeURIComponent(taskId)}`);
        if (!mountedRef.current) return;
        const raw = String((st as { status?: string })?.status || '').toUpperCase();
        const progress = Number((st as { progress?: number })?.progress ?? 0);
        setTask({ taskId, status: raw || 'RUNNING', progress: Number.isFinite(progress) ? progress : 0 });
        if (raw === 'SUCCEEDED' || raw === 'SUCCESS' || raw === 'FAILED') return;
        if (attempts >= MAX_ATTEMPTS) {
          setTask({ taskId, status: 'TIMEOUT', progress: 0 });
          return;
        }
        pollRef.current = window.setTimeout((): void => { void tick(); }, INTERVAL_MS);
      } catch {
        if (!mountedRef.current) return;
        setTask({ taskId, status: 'POLL_FAILED', progress: 0 });
      }
    };
    pollRef.current = window.setTimeout((): void => { void tick(); }, INTERVAL_MS);
  }, []);

  /** 预演（dryRun=true 同步报告，落真实计数） */
  const handlePreview = useCallback(async () => {
    setPreviewing(true);
    setResult(null);
    setTask(null);
    try {
      const resp = await knowledgeApi.triggerStructuredExtract({
        dryRun: true,
        mode: 'INCREMENTAL',
        ontologyId: selectedOntologyId || undefined,
      });
      const entities = resp?.entityCount ?? resp?.nodeCreated ?? 0;
      const relations = resp?.edgeCreated ?? 0;
      setResult({ ok: true, text: t('knowledge.extract.preview_result', { entities, relations }) });
    } catch (e) {
      setResult({ ok: false, text: `${t('knowledge.extract.submit_failed')}: ${e instanceof Error ? e.message : String(e)}` });
    } finally {
      setPreviewing(false);
    }
  }, [selectedOntologyId, t]);

  /** 执行（dryRun=false → runtime-task 异步，返回 taskId 后轮询） */
  const handleExecute = useCallback(async () => {
    setExecuting(true);
    setResult(null);
    setTask(null);
    try {
      const resp = await triggerStructuredExtract({ dryRun: false, mode: 'INCREMENTAL', ontologyId: selectedOntologyId || undefined });
      const taskId = resp?.taskId || resp?.jobId || '';
      if (taskId) {
        setTask({ taskId, status: 'SUBMITTED', progress: 0 });
        pollTask(taskId);
      } else {
        setResult({ ok: false, text: t('knowledge.extract.submit_failed') });
      }
    } catch (e) {
      setResult({ ok: false, text: `${t('knowledge.extract.submit_failed')}: ${e instanceof Error ? e.message : String(e)}` });
    } finally {
      setExecuting(false);
    }
  }, [selectedOntologyId, pollTask, t]);

  /** 轮询文档抽取状态 */
  const pollExtractStatus = useCallback((taskId: string) => {
    const INTERVAL_MS = 3000;
    const MAX_ATTEMPTS = 20;
    let attempts = 0;
    const tick = async () => {
      if (!mountedRef.current) return;
      attempts += 1;
      try {
        const st = await knowledgeApi.fetchExtractStatus(taskId);
        if (!mountedRef.current) return;
        const s = String(st?.status || '').toUpperCase();
        if (typeof st?.progress === 'number' && st.progress >= 0 && st.progress <= 1) setDocProgress(st.progress);
        if (s === 'SUCCEEDED') { setDocPhase('done'); return; }
        if (s === 'FAILED') { setDocPhase('failed'); setDocError(st?.statusMessage || t('knowledge.extract.doc_extract_failed')); return; }
        if (attempts >= MAX_ATTEMPTS) { setDocError(t('knowledge.extract.doc_status_timeout')); return; }
        pollRef.current = window.setTimeout((): void => { void tick(); }, INTERVAL_MS);
      } catch {
        if (!mountedRef.current) return;
        setDocPhase('failed');
        setDocError(t('knowledge.extract.doc_status_unavailable'));
      }
    };
    pollRef.current = window.setTimeout((): void => { void tick(); }, INTERVAL_MS);
  }, [t]);

  /** 上传文档 → docs/ingest → 轮询真实状态 */
  const handleDocFile = useCallback(async (file: File) => {
    setDocError(null);
    setDocFileName(file.name);
    setDocPhase('uploading');
    setDocProgress(0);
    try {
      const onProgress = (fraction: number) => setDocProgress(Math.max(0.02, fraction));
      const { taskId } = await knowledgeApi.uploadDocumentChunked(file, onProgress);
      setDocPhase('queued');
      setDocProgress(1);
      if (taskId) void pollExtractStatus(taskId);
      else { setDocPhase('failed'); setDocError(t('knowledge.extract.doc_status_unavailable')); }
    } catch (e) {
      setDocPhase('failed');
      setDocError(e instanceof Error ? e.message : String(e));
    }
  }, [pollExtractStatus, t]);

  useEffect(() => () => {
    mountedRef.current = false;
    if (pollRef.current) window.clearTimeout(pollRef.current);
  }, []);

  const docPhaseChipClass = (phase: typeof docPhase) => {
    if (phase === 'done') return `${styles.successBg} ${styles.successText}`;
    if (phase === 'failed') return `${styles.dangerBg} ${styles.dangerText}`;
    if (phase === 'uploading') return `${styles.accentBg} ${styles.accentText}`;
    if (phase === 'queued') return `${styles.warningBg} ${styles.warningText}`;
    return `${styles.badgeBg} ${styles.badgeText}`;
  };

  const docPhaseLabelKey = (phase: typeof docPhase) =>
    phase === 'done' ? 'knowledge.extract.doc_phase_done'
    : phase === 'failed' ? 'knowledge.extract.doc_phase_failed'
    : phase === 'uploading' ? 'knowledge.extract.doc_phase_uploading'
    : phase === 'queued' ? 'knowledge.extract.doc_phase_queued'
    : 'knowledge.extract.doc_phase_idle';

  const busy = previewing || executing;
  const taskDone = task && ['SUCCEEDED', 'SUCCESS', 'FAILED', 'TIMEOUT', 'POLL_FAILED'].includes(task.status);

  return (
    <div className={`grid grid-cols-1 lg:grid-cols-2 gap-3 ${styles.cardText}`}>
      {/* ═══════ 结构化抽取（本体级执行绑定） ═══════ */}
      <section className={`rounded-md border flex flex-col ${styles.cardBorder} ${styles.cardBg}`}>
        <header className={`flex items-center gap-2 px-3 py-2 border-b ${styles.cardBorder}`}>
          <Sparkles className={`w-4 h-4 ${styles.accentText}`} />
          <span className="text-sm font-semibold">{t('knowledge.extract.structured')}</span>
        </header>

        <div className="p-3 flex flex-col gap-3 flex-1">
          <label className="flex flex-col gap-1">
            <span className={`text-[10px] font-bold uppercase tracking-wider ${styles.cardTextMuted}`}>
              {t('knowledge.extract.scope_label')}
            </span>
            <select
              value={selectedOntologyId}
              onChange={(e) => { setSelectedOntologyId(e.target.value); setResult(null); setTask(null); }}
              disabled={ontologiesLoading || !!ontologiesError}
              className={`w-full px-2.5 py-1.5 text-[11px] rounded border outline-none disabled:opacity-50 ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}`}
            >
              {ontologiesLoading && <option value="">{t('knowledge.extract.scope_loading')}</option>}
              {!ontologiesLoading && ontologiesError && <option value="">{t('knowledge.extract.scope_unavailable')}</option>}
              {!ontologiesLoading && !ontologiesError && ontologies.length === 0 && (
                <option value="">{t('knowledge.extract.scope_empty')}</option>
              )}
              {ontologies.map((o) => (
                <option key={o.id} value={o.id}>{o.name || o.code || o.id}</option>
              ))}
            </select>
            {ontologiesError && (
              <span className={`text-[10px] font-mono truncate ${styles.dangerText}`} title={ontologiesError}>{ontologiesError}</span>
            )}
          </label>

          <div className="flex items-center gap-2 mt-auto">
            <button
              type="button"
              onClick={() => void handlePreview()}
              disabled={busy}
              className={`flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-md text-[11px] font-bold border cursor-pointer disabled:opacity-50 ${styles.cardBorder} ${styles.cardText}`}
            >
              {previewing ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Play className="w-3.5 h-3.5" />}
              {t('knowledge.extract.preview_button')}
            </button>
            <button
              type="button"
              onClick={() => void handleExecute()}
              disabled={busy}
              className={`flex-1 inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-md text-[11px] font-bold border cursor-pointer disabled:opacity-50 ${styles.accentBg} ${styles.accentText} ${styles.accentBorder}`}
            >
              {executing ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Send className="w-3.5 h-3.5" />}
              {t('knowledge.extract.execute_button')}
            </button>
          </div>

          {result && (
            <div className={`px-2 py-1 rounded text-[10px] font-mono flex items-center gap-1.5 ${result.ok ? `${styles.successBg} ${styles.successText}` : `${styles.dangerBg} ${styles.dangerText}`}`}>
              {result.ok ? <Check className="w-3 h-3 shrink-0" /> : <AlertCircle className="w-3 h-3 shrink-0" />}
              <span className="whitespace-pre-line">{result.text}</span>
            </div>
          )}

          {task && (
            <div className={`px-2 py-1.5 rounded border text-[10px] font-mono flex items-center gap-2 ${
              task.status === 'FAILED' || task.status === 'TIMEOUT' || task.status === 'POLL_FAILED'
                ? `${styles.dangerBorder} ${styles.dangerText}`
                : task.status === 'SUCCEEDED' || task.status === 'SUCCESS'
                  ? `${styles.successBg} ${styles.successText}`
                  : `${styles.warningBg} ${styles.warningText}`
            }`}>
              <span className="font-bold">{task.status}</span>
              {!taskDone && <span>{Math.round((task.progress || 0) * 100)}%</span>}
              <span className="truncate opacity-70">{task.taskId}</span>
              {taskDone && (
                <a
                  href={TASK_CENTER_HASH}
                  className={`ml-auto inline-flex items-center gap-0.5 underline shrink-0 ${styles.accentText}`}
                >
                  {t('knowledge.extract.goto_task_center')}
                  <ExternalLink className="w-2.5 h-2.5" />
                </a>
              )}
            </div>
          )}
        </div>
      </section>

      {/* ═══════ 文档接入 ═══════ */}
      <section className={`rounded-md border flex flex-col ${styles.cardBorder} ${styles.cardBg}`}>
        <header className={`flex items-center gap-2 px-3 py-2 border-b ${styles.cardBorder}`}>
          <FileUp className={`w-4 h-4 ${styles.accentText}`} />
          <span className="text-sm font-semibold">{t('knowledge.extract.document')}</span>
        </header>

        <div className="p-3 flex flex-col gap-3 flex-1">
          <div className={`px-2.5 py-1.5 rounded border text-[10px] font-mono ${styles.inputBorder} ${styles.sidebarBg} ${styles.cardTextMuted}`}>
            {t('knowledge.extract.doc_pipeline_hint')}
          </div>

          <input
            ref={fileInputRef}
            type="file"
            accept=".pdf,.doc,.docx,.txt,.md,.markdown,.html,.htm,.xls,.xlsx,.ppt,.pptx"
            className="hidden"
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void handleDocFile(f);
              e.target.value = '';
            }}
          />
          <button
            type="button"
            onClick={() => fileInputRef.current?.click()}
            disabled={docPhase === 'uploading' || docPhase === 'queued'}
            className={`w-full inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-md text-[11px] font-bold border cursor-pointer disabled:opacity-50 ${styles.accentBg} ${styles.accentText} ${styles.accentBorder}`}
          >
            {docPhase === 'uploading' ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <FileUp className="w-3.5 h-3.5" />}
            {docPhase === 'uploading'
              ? t('knowledge.extract.doc_uploading', { percent: Math.round(docProgress * 100) })
              : t('knowledge.extract.doc_upload_button')}
          </button>

          {docPhase !== 'idle' && (
            <div className="flex items-center gap-1.5 flex-wrap">
              <span className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[9px] font-mono font-bold ${docPhaseChipClass(docPhase)}`}>
                {t(docPhaseLabelKey(docPhase))}
              </span>
              {docFileName && (
                <span className={`text-[10px] font-mono truncate max-w-[55%] ${styles.muted}`}>{docFileName}</span>
              )}
            </div>
          )}
          {docError && <p className={`text-[10px] font-mono truncate ${styles.dangerText}`}>{docError}</p>}
        </div>
      </section>
    </div>
  );
}
