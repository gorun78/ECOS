/**
 * useLogicPipelineRun — LogicView 画布执行引擎（P0-04 与后端生命周期对齐）。
 *
 * <p>P0-01/P0-04 改造要点（2026-12-04）：</p>
 * <ul>
 *   <li>执行经持久化 Run 端点（POST /aip/pipelines/{id}/runs 提交即返回 runId），
 *       定义以 DB 定义为唯一事实源（禁请求体图绕过已存定义与权限）；</li>
 *   <li>轮询失败 ≠ 执行失败：区分 4xx/网络错误，指数退避（2s→4s→8s 封顶 10s）重试，
 *       仅显式终态（FAILED/CANCELLED/TIMED_OUT）才置失败，节点不因瞬时抖动被误判 error；</li>
 *   <li>取消走服务端 CANCEL 端点，切 pipeline/卸载只清理本地轮询，**不再把节点重置 idle 掩盖在途运行**；</li>
 *   <li>5min 超时定时器存 ref 并随清理释放；超时后节点置 error 并如实提示（服务端看护会置 TIMED_OUT）；</li>
 *   <li>挂起（PENDING_APPROVAL）显示为等待审批，不视为失败。</li>
 * </ul>
 * @license Apache-2.0
 */
import { useCallback, useEffect, useRef, useState, type Dispatch, type SetStateAction } from 'react';
import type { Node, Edge } from '@xyflow/react';
import {
  startPipelineRun as apiStartRun,
  fetchPipelineRun,
  cancelPipelineRun,
  type AipPipelineRunView,
} from '../pipelineRunApi';
import { useLanguage } from '../../../components/LanguageContext';
import type { AIPLogicPipeline, LogicNodeData, LogicEdgeData, LogicNodeStatus } from '../../../types/aiworkbench';
import type { NodeTrace } from './types';

const BASE_POLL_MS = 2_000;
const MAX_POLL_MS = 10_000;
const TOTAL_TIMEOUT_MS = 300_000;
/** P0-04：在途 runId 的本地持久键（刷新后恢复轮询；终态即清除）。 */
const RUN_ID_STORAGE_KEY = 'ecos.aiworkbench.logic.lastRunId';

function isTerminal(status: string | undefined): boolean {
  return status === 'SUCCEEDED' || status === 'FAILED'
    || status === 'CANCELLED' || status === 'TIMED_OUT' || status === 'REJECTED';
}

export default function useLogicPipelineRun({
  nodes,
  edges,
  selectedPipeline,
  selectedPipelineId,
  setNodes,
  showToast,
}: {
  nodes: Node<LogicNodeData>[];
  edges: Edge<LogicEdgeData>[];
  selectedPipeline: AIPLogicPipeline | undefined;
  selectedPipelineId: string;
  setNodes: Dispatch<SetStateAction<Node<LogicNodeData>[]>>;
  showToast?: (type: 'success' | 'info' | 'error', msg: string) => void;
}) {
  const { t } = useLanguage();

  const [isExecuting, setIsExecuting] = useState(false);
  const [logs, setLogs] = useState<string[]>([]);
  const [showLogs, setShowLogs] = useState(false);
  const [totalDuration, setTotalDuration] = useState<number | null>(null);
  const [traceMap, setTraceMap] = useState<Record<string, NodeTrace>>({});
  /** 当前运行 runId（取消/重建用） */
  const [currentRunId, setCurrentRunId] = useState<string | null>(null);
  /** 是否等待审批（PENDING_APPROVAL） */
  const [pendingApproval, setPendingApproval] = useState(false);

  const pollTimerRef = useRef<number | null>(null);
  const timeoutTimerRef = useRef<number | null>(null);
  const runStartRef = useRef<number | null>(null);
  const runIdRef = useRef<string | null>(null);

  /** 只清本地定时器（不动节点/不掩盖在途状态）；服务端运行继续，可通过 runId 恢复 */
  const stopTimers = useCallback(() => {
    if (pollTimerRef.current != null) {
      window.clearInterval(pollTimerRef.current);
      pollTimerRef.current = null;
    }
    if (timeoutTimerRef.current != null) {
      window.clearTimeout(timeoutTimerRef.current);
      timeoutTimerRef.current = null;
    }
    runStartRef.current = null;
  }, []);

  const applyTraces = useCallback((traces: AipPipelineRunView['nodeTraces']) => {
    if (!traces || Object.keys(traces).length === 0) return;
    const next: Record<string, NodeTrace> = {};
    setNodes(prev => prev.map(n => {
      const tr = traces[n.id];
      if (!tr) return n;
      const st: LogicNodeStatus = tr.status === 'success' ? 'success'
        : tr.status === 'failed' ? 'error'
        : tr.status === 'skipped' ? 'idle'
        : 'running';
      next[n.id] = { status: st, latencyMs: tr.latencyMs, error: tr.error } as NodeTrace;
      return { ...n, data: { ...n.data, status: st } };
    }));
    setTraceMap(next);
  }, [setNodes]);

  const startPipelineRun = useCallback(async () => {
    if (!selectedPipeline) return;
    if (nodes.length === 0) {
      showToast?.('error', t('aiworkbench.logic.run.emptyCanvas'));
      return;
    }
    stopTimers();
    setIsExecuting(true);
    setShowLogs(true);
    setLogs([]);
    setTotalDuration(null);
    setTraceMap({});
    setPendingApproval(false);
    runStartRef.current = Date.now();
    setNodes(prev => prev.map(n => ({ ...n, data: { ...n.data, status: 'running' as LogicNodeStatus } })));

    // 入参只发送声明的 inputs（图以 DB 定义为唯一事实源，不再随请求体传节点图）
    const inputParams: Record<string, unknown> = {};
    for (const inp of selectedPipeline.inputs || []) {
      inputParams[inp.name] = selectedPipeline.testInputs?.[inp.name] || '';
    }

    let runId = '';
    try {
      const view = await apiStartRun(selectedPipeline.id, {
        ...inputParams,
        timeoutMillis: TOTAL_TIMEOUT_MS,
      });
      runId = view?.runId || view?.executionId || '';
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      showToast?.('error', `${t('aiworkbench.logic.run.serviceUnavailable')}: ${msg}`);
      setNodes(prev => prev.map(n => ({ ...n, data: { ...n.data, status: 'idle' as LogicNodeStatus } })));
      setIsExecuting(false);
      stopTimers();
      return;
    }
    if (!runId) {
      showToast?.('error', t('aiworkbench.logic.run.failedNoId'));
      setNodes(prev => prev.map(n => ({ ...n, data: { ...n.data, status: 'idle' as LogicNodeStatus } })));
      setIsExecuting(false);
      stopTimers();
      return;
    }
    runIdRef.current = runId;
    setCurrentRunId(runId);
    // P0-04：持久化 runId，刷新页面后可恢复对在途运行的轮询
    try { window.localStorage.setItem(RUN_ID_STORAGE_KEY, runId); } catch { /* 隐私模式忽略 */ }
    setLogs([t('aiworkbench.logic.run.started', { id: runId })]);

    // 指数退避轮询（连续失败才拉长间隔；成功一次即复位）
    let delay = BASE_POLL_MS;
    let pollErrors = 0;

    const finish = (view: AipPipelineRunView) => {
      stopTimers();
      setIsExecuting(false);
      // P0-04：终态清除本地 runId（下次挂载只恢复真正在途的运行）
      try { window.localStorage.removeItem(RUN_ID_STORAGE_KEY); } catch { /* 忽略 */ }
      setTotalDuration(Date.now() - (runStartRef.current || Date.now()));
      applyTraces(view.nodeTraces);
      if (view.status === 'SUCCEEDED') {
        showToast?.('success', t('aiworkbench.logic.run.success'));
      } else if (view.status === 'PENDING_APPROVAL') {
        setPendingApproval(true);
        showToast?.('info', t('aiworkbench.logic.run.pendingApproval'));
      } else {
        showToast?.('error', t('aiworkbench.logic.run.fail',
          { msg: view.errorMessage || view.status }));
      }
    };

    const pollOnce = async (): Promise<void> => {
      try {
        const view = await fetchPipelineRun(runId);
        pollErrors = 0;
        delay = BASE_POLL_MS;
        applyTraces(view.nodeTraces);
        if (view.status === 'PENDING_APPROVAL') {
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          setLogs(prev => [...prev, t('aiworkbench.logic.run.pendingApproval')]);
          finish(view);
          return;
        }
        setLogs(prev => [...prev, view.status === 'RUNNING' || view.status === 'QUEUED'
          ? t('aiworkbench.logic.run.polling', { id: runId })
          : t('aiworkbench.logic.run.finished', { msg: view.errorMessage || view.status, elapsed: Date.now() - (runStartRef.current || Date.now()) })]);
        if (isTerminal(view.status)) {
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          finish(view);
        }
      } catch (e) {
        // 瞬时失败（网络抖动/网关 5xx）≠ 执行失败：退避重试，节点保持当前状态
        pollErrors++;
        const msg = e instanceof Error ? e.message : String(e);
        setLogs(prev => [...prev, `poll retry #${pollErrors}: ${msg}`]);
        if (pollErrors >= 3) {
          // 连续三次不可达：如实提示「失联」，但节点不判 error（服务端仍在跑），保留 runId 供恢复
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          showToast?.('error', `${t('aiworkbench.logic.run.pollFailed')}: ${msg}`);
          setIsExecuting(false);
          stopTimers();
          return;
        }
        if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); }
        delay = Math.min(delay * 2, MAX_POLL_MS);
        pollTimerRef.current = window.setInterval(pollOnce, delay);
      }
    };

    pollOnce();
    pollTimerRef.current = window.setInterval(pollOnce, delay);

    // 5min 整体超时：本地提示并结束本地轮询；服务端看护独立置 TIMED_OUT
    timeoutTimerRef.current = window.setTimeout(() => {
      if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
      setLogs(prev => [...prev, t('aiworkbench.logic.run.timeout')]);
      showToast?.('error', t('aiworkbench.logic.run.timeout'));
      setNodes(prev => prev.map(n => n.data.status === 'running'
        ? { ...n, data: { ...n.data, status: 'error' as LogicNodeStatus } } : n));
      setIsExecuting(false);
    }, TOTAL_TIMEOUT_MS);
  }, [nodes, edges, selectedPipeline, stopTimers, showToast, t, setNodes, applyTraces]);

  /** 取消当前运行（服务端 CANCEL；终态 409 视为已结束）。 */
  const cancelPipelineRunNow = useCallback(async () => {
    const runId = runIdRef.current;
    if (!runId) return;
    try {
      await cancelPipelineRun(runId);
      setLogs(prev => [...prev, t('aiworkbench.logic.run.cancelling', { id: runId })]);
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setLogs(prev => [...prev, `cancel rejected: ${msg}`]);
    }
  }, [t]);

  /** 切 pipeline / 卸载：只停本地定时器，不重置节点（在途运行真实状态保留在服务端）。 */
  useEffect(() => {
    return () => stopTimers();
  }, [selectedPipelineId, stopTimers]);

  // P0-04：刷新/重挂载时恢复在途运行（服务端 Run 为事实源；终态 runId 已在 finish 清除）
  const tRef = useRef(t);
  tRef.current = t;
  const showToastRef = useRef(showToast);
  showToastRef.current = showToast;
  const applyTracesRef = useRef(applyTraces);
  applyTracesRef.current = applyTraces;

  useEffect(() => {
    let restored: string | null = null;
    try { restored = window.localStorage.getItem(RUN_ID_STORAGE_KEY); } catch { /* 忽略 */ }
    if (!restored) return;
    let cancelled = false;
    runIdRef.current = restored;
    setCurrentRunId(restored);
    setIsExecuting(true);
    runStartRef.current = Date.now();
    setLogs([tRef.current('aiworkbench.logic.run.resumed', { id: restored })]);

    let delay = BASE_POLL_MS;
    let errors = 0;
    const poll = async () => {
      if (cancelled) return;
      try {
        const view = await fetchPipelineRun(restored as string);
        errors = 0;
        delay = BASE_POLL_MS;
        applyTracesRef.current(view.nodeTraces);
        if (view.status === 'PENDING_APPROVAL') {
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          setPendingApproval(true);
          setIsExecuting(false);
          return;
        }
        if (isTerminal(view.status)) {
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          try { window.localStorage.removeItem(RUN_ID_STORAGE_KEY); } catch { /* 忽略 */ }
          setIsExecuting(false);
          if (view.status === 'SUCCEEDED') {
            showToastRef.current?.('success', tRef.current('aiworkbench.logic.run.success'));
          } else {
            showToastRef.current?.('error', tRef.current('aiworkbench.logic.run.fail',
              { msg: view.errorMessage || view.status }));
          }
        }
      } catch {
        errors++;
        if (errors >= 3) {
          // 三次不可达：停止轮询但保留 runId（服务端可能仍在跑，下次刷新再试）
          if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); pollTimerRef.current = null; }
          setIsExecuting(false);
          return;
        }
        delay = Math.min(delay * 2, MAX_POLL_MS);
        if (pollTimerRef.current != null) { window.clearInterval(pollTimerRef.current); }
        pollTimerRef.current = window.setInterval(poll, delay);
      }
    };
    poll();
    pollTimerRef.current = window.setInterval(poll, delay);
    return () => {
      cancelled = true;
      stopTimers();
    };
  }, [selectedPipelineId, stopTimers]);

  return {
    isExecuting,
    logs,
    setLogs,
    showLogs,
    setShowLogs,
    totalDuration,
    traceMap,
    currentRunId,
    pendingApproval,
    startPipelineRun,
    cancelPipelineRun: cancelPipelineRunNow,
  };
}
