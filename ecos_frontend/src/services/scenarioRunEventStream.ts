/**
 * scenarioRunEventStream.ts — 场景运行事件流客户端（T-3.2，2026-12-01）。
 *
 * 对接后端 `GET /api/v1/workspace/question-runs/{runId}/events`（SSE）：
 *  - 维护 lastEventId，断线自动重连带 Last-Event-ID（续传不丢不重）；
 *  - 事件按 (runId, seq) 去重；
 *  - 收到 terminal 事件后停止订阅（终态以落库为准，事件流只负责过程可观测）；
 *  - 返回 disposer，组件卸载时必须调用（T-3.2 A4：卸载关闭连接）。
 *
 * 浏览器原生 EventSource 无法附加 Authorization 头——本项目 API 走 cookie/BFF
 * （与既有 apiFetch 同源），故直接用 EventSource；若未来改为 Bearer，需换
 * fetch+ReadableStream 实现（见 services/agentLoopStream.ts 的既有做法）。
 *
 * @license Apache-2.0
 */
import { WORKSPACE_ANALYSES_BASE } from './scenarioAnalysisBase';

/** 事件体（与后端 ScenarioRunEventStream.publish 一致）。 */
export interface RunNodeEvent {
  runId: string;
  seq: number;
  nodeId: string;
  nodeLabel: string;
  status: string;
  elapsedMs: number | null;
  outputSummary: string | null;
  terminal: boolean;
  timestamp: number;
}

export interface SubscribeOptions {
  runId: string;
  /** 已收到的最后 seq（续传起点）。 */
  lastEventId?: number;
  /** 单条事件回调（已去重）。 */
  onEvent: (e: RunNodeEvent) => void;
  /** 终态事件到达后回调（随后连接自动关闭）。 */
  onTerminal?: (e: RunNodeEvent) => void;
  /** 断线重连前的通知（attempt 从 1 起）。 */
  onReconnect?: (attempt: number) => void;
}

const MAX_RECONNECT = 5;

/**
 * 订阅运行事件流。返回 dispose 函数（组件卸载时调用）。
 */
export function subscribeRunEvents(opts: SubscribeOptions): () => void {
  const { runId } = opts;
  let lastSeq = opts.lastEventId ?? 0;
  let closed = false;
  let attempt = 0;
  let es: EventSource | null = null;
  let timer: ReturnType<typeof setTimeout> | null = null;

  const seen = new Set<number>();

  const cleanup = () => {
    if (timer) {
      clearTimeout(timer);
      timer = null;
    }
    if (es) {
      es.close();
      es = null;
    }
  };

  const open = () => {
    if (closed) return;
    cleanup();
    const qs = lastSeq > 0 ? `?lastEventId=${lastSeq}` : '';
    es = new EventSource(`${WORKSPACE_ANALYSES_BASE}/question-runs/${encodeURIComponent(runId)}/events${qs}`);

    es.addEventListener('node', (msg: MessageEvent) => {
      if (closed) return;
      attempt = 0;
      let ev: RunNodeEvent;
      try {
        ev = JSON.parse(msg.data) as RunNodeEvent;
      } catch {
        return; // 非 JSON 帧忽略（不崩 UI）
      }
      if (typeof ev.seq !== 'number') return;
      if (seen.has(ev.seq)) return; // 去重：断线重连回放与实时可能重叠
      seen.add(ev.seq);
      if (ev.seq > lastSeq) lastSeq = ev.seq;
      opts.onEvent(ev);
      if (ev.terminal) {
        opts.onTerminal?.(ev);
        closed = true;
        cleanup();
      }
    });

    es.onerror = () => {
      if (closed) return;
      cleanup();
      if (attempt >= MAX_RECONNECT) {
        // 放弃重连：不影响已展示内容（终态以落库查询兜底）
        return;
      }
      attempt += 1;
      opts.onReconnect?.(attempt);
      // 指数退避：1s, 2s, 4s, 8s, 16s
      timer = setTimeout(open, Math.min(1000 * 2 ** (attempt - 1), 16000));
    };
  };

  open();

  return () => {
    closed = true;
    cleanup();
  };
}
