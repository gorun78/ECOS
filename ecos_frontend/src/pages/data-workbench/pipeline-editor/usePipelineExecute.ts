/**
 * usePipelineExecute — 管道执行 + 逐节点状态轮询（从 PipelineFlowEditor 抽出，控行数）。
 *
 * 执行状态收敛：提交即返回（异步执行），随后按 taskId 轮询真实状态；
 * 进度驱动画布逐节点着色（不一次涂全体），终态按真实结果收敛，绝不伪造成功。
 *
 * @license Apache-2.0
 */

import { useCallback, useEffect, useRef } from 'react';
import type { Dispatch, SetStateAction } from 'react';
import type { Edge, Node } from '@xyflow/react';
import { getErrorMessage } from '../helpers';

interface Params {
  nodes: Node[];
  edges: Edge[];
  pipelineId?: string;
  onExecute: (pipelineId: string) => void | Promise<{ executionId?: string; status?: string; taskId?: string } | null>;
  runValidation: () => boolean;
  setNodes: Dispatch<SetStateAction<Node[]>>;
  showToast: (type: 'success' | 'error' | 'info', msg: string) => void;
  t: (key: string, params?: Record<string, string | number>) => string;
}

const BAD_STATUSES = ['failed', 'error', 'cancelled', 'canceled', 'timeout'];
const DONE_STATUSES = ['success', 'succeeded', 'completed', 'finished', 'done'];
const POLL_DONE = ['succeeded', 'success', 'completed', 'finished'];
const POLL_BAD = ['failed', 'error', 'cancelled', 'canceled', 'timeout'];

/** 简易拓扑序（Kahn）：用于把「当前步」翻译成「已完成的节点集」。 */
function topoOrderOf(nodes: Node[], edges: Edge[]): string[] {
  const ids = nodes.map((n) => n.id);
  const indeg = new Map<string, number>(ids.map((id): [string, number] => [id, 0]));
  const adj = new Map<string, string[]>(ids.map((id): [string, string[]] => [id, []]));
  edges.forEach((e) => {
    if (!indeg.has(e.source) || !indeg.has(e.target)) return;
    indeg.set(e.target, (indeg.get(e.target) || 0) + 1);
    adj.get(e.source)?.push(e.target);
  });
  const queue = ids.filter((id) => (indeg.get(id) || 0) === 0);
  const order: string[] = [];
  while (queue.length > 0) {
    const cur = queue.shift()!;
    order.push(cur);
    for (const next of adj.get(cur) || []) {
      const d = (indeg.get(next) || 0) - 1;
      indeg.set(next, d);
      if (d === 0) queue.push(next);
    }
  }
  return order;
}

export function usePipelineExecute(p: Params): { handleExecute: () => Promise<void> } {
  const { nodes, edges, pipelineId, onExecute, runValidation, setNodes, showToast, t } = p;
  const execPollRef = useRef<number | null>(null);
  const stopExecPoll = useCallback(() => {
    if (execPollRef.current !== null) {
      window.clearInterval(execPollRef.current);
      execPollRef.current = null;
    }
  }, []);
  useEffect(() => stopExecPoll, [stopExecPoll]);

  const paintAll = useCallback((nodeStatus: 'running' | 'success' | 'error' | 'idle') => {
    setNodes((nds) => nds.map((n) => ({ ...n, data: { ...(n.data as Record<string, unknown>), nodeStatus } })));
  }, [setNodes]);

  const handleExecute = useCallback(async () => {
    if (nodes.length === 0) {
      showToast('error', t('dw.pipeline.editor.canvasEmpty'));
      return;
    }
    if (!runValidation()) return;
    // 无 id 绝不能拿管道名当 id 发给后端（假执行）。
    if (!pipelineId) {
      showToast('error', t('dw.pipeline.editor.saveBeforeExecute'));
      return;
    }
    stopExecPoll();
    let res: { executionId?: string; status?: string; taskId?: string } | null | void = null;
    try {
      res = await Promise.resolve(onExecute(pipelineId));
    } catch (e) {
      showToast('error', t('dw.pipeline.editor.executeFailed', { error: getErrorMessage(e) }));
      return;
    }
    if (!res) {
      showToast('error', t('dw.pipeline.editor.executeUnreachable'));
      return;
    }
    const st = (res.status || '').toLowerCase();
    if (BAD_STATUSES.includes(st)) {
      paintAll('error');
      showToast('error', t('dw.pipeline.editor.executeFailedStatus', { status: res.status || 'failed' }));
      return;
    }
    if (DONE_STATUSES.includes(st)) {
      paintAll('success');
      showToast('success', t('dw.pipeline.editor.executeSuccess'));
      return;
    }
    // 已提交（异步）：先全部置 running，再按轮询进度收敛
    paintAll('running');
    showToast('info', t('dw.pipeline.editor.executeTriggered'));
    const taskId = res.taskId;
    if (!taskId) return;
    const topoOrder = topoOrderOf(nodes, edges);
    execPollRef.current = window.setInterval(async () => {
      try {
        const { fetchPipelineTaskStatus } = await import('../api');
        const snap = await fetchPipelineTaskStatus(taskId);
        const pollStatus = (snap.status || '').toLowerCase();
        const curIdx = snap.currentStepId ? topoOrder.indexOf(snap.currentStepId) : -1;
        const pollDone = POLL_DONE.includes(pollStatus);
        const pollBad = POLL_BAD.includes(pollStatus);
        setNodes((nds) => nds.map((n) => {
          const idxInOrder = topoOrder.indexOf(n.id);
          let nodeStatus = ((n.data as Record<string, unknown>).nodeStatus || 'idle') as 'idle' | 'running' | 'success' | 'error';
          if (pollDone) {
            nodeStatus = 'success';
          } else if (pollBad) {
            if (idxInOrder >= 0 && curIdx >= 0) {
              nodeStatus = idxInOrder < curIdx ? 'success' : idxInOrder === curIdx ? 'error' : 'idle';
            } else {
              nodeStatus = 'error';
            }
          } else if (curIdx >= 0 && idxInOrder >= 0) {
            nodeStatus = idxInOrder < curIdx ? 'success' : idxInOrder === curIdx ? 'running' : 'idle';
          }
          return { ...n, data: { ...(n.data as Record<string, unknown>), nodeStatus } };
        }));
        if (pollDone) {
          stopExecPoll();
          showToast('success', t('dw.pipeline.editor.executeSuccess'));
        } else if (pollBad) {
          stopExecPoll();
          showToast('error', t('dw.pipeline.editor.executeFailedStatus', {
            status: snap.status || 'failed',
          }));
        }
      } catch {
        // 单次轮询失败继续；后端不可达时由终态缺失自然收敛（不伪造成功）
      }
    }, 1500);
  }, [nodes, edges, pipelineId, onExecute, runValidation, setNodes, showToast, t, stopExecPoll, paintAll]);

  return { handleExecute };
}
