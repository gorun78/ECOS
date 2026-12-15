/**
 * usePipelineDebugControls — 调试会话控制处理器（从 PipelineFlowEditor 抽出，控行数）。
 *
 * 只认真实后端会话：后端不可达 / 无 sessionId ⇒ 显式报错并保持 idle，绝不伪造本地调试会话。
 *
 * @license Apache-2.0
 */

import { useCallback } from 'react';
import type { Dispatch, SetStateAction } from 'react';
import type { Edge, Node } from '@xyflow/react';
import type { Breakpoint } from '../pipelineDebugApi';
import type { DebugState } from './DebugPanel';

interface Params {
  nodes: Node[];
  edges: Edge[];
  breakpoints: Breakpoint[];
  definitionId?: string;
  pipelineName: string;
  debugState: DebugState;
  sessionId: string | null;
  setSessionId: (v: string | null) => void;
  setDebugState: (v: DebugState) => void;
  setBreakpoints: Dispatch<SetStateAction<Breakpoint[]>>;
  setInvalidNodeIds: Dispatch<SetStateAction<Set<string>>>;
  setNodes: Dispatch<SetStateAction<Node[]>>;
  showToast: (type: 'success' | 'error' | 'info', msg: string) => void;
  t: (key: string) => string;
}

export interface DebugControls {
  onStart: () => Promise<void>;
  onStepOver: () => Promise<void>;
  onContinue: () => Promise<void>;
  onStop: () => Promise<void>;
  onReset: () => void;
}

function mapSessionState(state?: string): DebugState {
  if (state === 'broken' || state === 'paused' || state === 'awaiting') return 'paused';
  if (state === 'completed' || state === 'failed' || state === 'stopped') return 'idle';
  return 'running';
}

export function usePipelineDebugControls(p: Params): DebugControls {
  const {
    nodes, edges, breakpoints, definitionId, pipelineName, debugState, sessionId,
    setSessionId, setDebugState, setBreakpoints, setInvalidNodeIds, setNodes,
    showToast, t,
  } = p;
  const unavailableMsg = useCallback(
    () => showToast('error', t('dw.pipeline.debug.backendUnavailable')),
    [showToast, t],
  );

  const onStart = useCallback(async () => {
    if (breakpoints.length === 0) {
      showToast('error', t('dw.pipeline.debug.startDisabled'));
      return;
    }
    try {
      const { startDebugSession } = await import('../pipelineDebugApi');
      const adhocNodes = nodes.map((n) => {
        const cfg = n.data as unknown as { nodeType?: string; config?: Record<string, unknown> };
        const typeRaw = (cfg?.nodeType as string | number | undefined) ?? n.type ?? 'TRANSFORM_SQL';
        return {
          nodeId: n.id,
          type: typeof typeRaw === 'string' ? typeRaw : String(typeRaw),
          config: (cfg?.config || {}) as Record<string, unknown>,
          dependsOn: edges.filter((e) => e.target === n.id).map((e) => e.source),
        };
      });
      const snap = await startDebugSession({
        definitionId,
        definition: !definitionId ? { name: pipelineName, nodes: adhocNodes } : undefined,
        breakpoints: breakpoints.map((b) => ({ nodeId: b.nodeId, condition: b.condition })),
      });
      if (snap?.sessionId) {
        setSessionId(snap.sessionId);
        setDebugState(mapSessionState(snap.state));
        return;
      }
    } catch (e) {
      console.warn('[pipeline-debug] startDebugSession failed:', e);
    }
    // 后端不可达：明示降级，不伪造会话、不进入 running
    setSessionId(null);
    setDebugState('idle');
    unavailableMsg();
  }, [breakpoints, showToast, t, nodes, edges, definitionId, pipelineName,
    setSessionId, setDebugState, unavailableMsg]);

  const onStepOver = useCallback(async () => {
    if (debugState !== 'paused' && debugState !== 'running') return;
    if (!sessionId) {
      unavailableMsg();
      return;
    }
    try {
      const { stepDebugSession } = await import('../pipelineDebugApi');
      const snap = await stepDebugSession(sessionId);
      if (!snap) {
        unavailableMsg();
        return;
      }
      setDebugState(mapSessionState(snap.state));
    } catch (e) {
      console.warn('[pipeline-debug] stepDebugSession failed:', e);
      unavailableMsg();
    }
  }, [debugState, sessionId, setDebugState, unavailableMsg]);

  const onContinue = useCallback(async () => {
    if (debugState !== 'paused' || !sessionId) {
      if (debugState !== 'idle' && !sessionId) unavailableMsg();
      return;
    }
    try {
      const { continueDebugSession } = await import('../pipelineDebugApi');
      const snap = await continueDebugSession(sessionId);
      if (!snap) {
        unavailableMsg();
        return;
      }
      setDebugState(mapSessionState(snap.state));
    } catch (e) {
      console.warn('[pipeline-debug] continueDebugSession failed:', e);
      unavailableMsg();
    }
  }, [debugState, sessionId, setDebugState, unavailableMsg]);

  const onStop = useCallback(async () => {
    if (debugState === 'idle') return;
    if (sessionId) {
      try {
        const { stopDebugSession } = await import('../pipelineDebugApi');
        await stopDebugSession(sessionId);
      } catch (e) {
        console.warn('[pipeline-debug] stopDebugSession failed:', e);
      }
    }
    setDebugState('idle');
    setSessionId(null);
    setNodes((nds) => nds.map((n) => ({
      ...n,
      data: { ...(n.data as Record<string, unknown>), nodeStatus: 'idle' },
    })));
  }, [debugState, sessionId, setDebugState, setSessionId, setNodes]);

  const onReset = useCallback(() => {
    setBreakpoints([]);
    setDebugState('idle');
    setSessionId(null);
    setInvalidNodeIds(new Set());
    setNodes((nds) => nds.map((n) => ({
      ...n,
      data: { ...(n.data as Record<string, unknown>), nodeStatus: 'idle' },
    })));
  }, [setBreakpoints, setDebugState, setSessionId, setInvalidNodeIds, setNodes]);

  return { onStart, onStepOver, onContinue, onStop, onReset };
}
