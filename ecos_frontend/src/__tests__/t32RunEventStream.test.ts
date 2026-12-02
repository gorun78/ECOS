import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

/**
 * T-3.2（2026-12-01）验收：SSE 客户端订阅语义。
 *
 * A1 事件按序到达；A2 断线重连带 lastEventId（续传）；A3 (runId,seq) 去重；
 * A4 卸载时关闭连接；terminal 事件到达后停止订阅。
 *
 * 通过 mock 全局 EventSource 驱动（不触网）。
 */
type Listener = (msg: { data: string }) => void;

class MockEventSource {
  static instances: MockEventSource[] = [];
  url: string;
  listeners = new Map<string, Set<Listener>>();
  onerror: (() => void) | null = null;
  closed = false;

  constructor(url: string) {
    this.url = url;
    MockEventSource.instances.push(this);
  }

  addEventListener(name: string, fn: Listener) {
    if (!this.listeners.has(name)) this.listeners.set(name, new Set());
    this.listeners.get(name)!.add(fn);
  }

  emit(name: string, payload: unknown) {
    this.listeners.get(name)?.forEach((fn) => fn({ data: JSON.stringify(payload) }));
  }

  error() {
    this.onerror?.();
  }

  close() {
    this.closed = true;
  }
}

function ev(seq: number, terminal = false) {
  return {
    runId: 'run-1', seq, nodeId: 'n' + seq, nodeLabel: '节点' + seq,
    status: 'success', elapsedMs: 10, outputSummary: null as string | null, terminal,
    timestamp: Date.now(),
  };
}

describe('T-3.2 scenarioRunEventStream', () => {
  let subscribeRunEvents: typeof import('../services/scenarioRunEventStream')['subscribeRunEvents'];

  beforeEach(async () => {
    vi.resetModules();
    MockEventSource.instances = [];
    (globalThis as unknown as { EventSource: typeof MockEventSource }).EventSource = MockEventSource;
    ({ subscribeRunEvents } = await import('../services/scenarioRunEventStream'));
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('A1: 事件按序回调', () => {
    const got: number[] = [];
    const dispose = subscribeRunEvents({ runId: 'run-1', onEvent: (e) => got.push(e.seq) });
    const es = MockEventSource.instances.at(-1)!;
    es.emit('node', ev(1));
    es.emit('node', ev(2));
    expect(got).toEqual([1, 2]);
    dispose();
  });

  it('A3: 重复 seq 去重（重连回放不重复）', () => {
    const got: number[] = [];
    const dispose = subscribeRunEvents({ runId: 'run-1', onEvent: (e) => got.push(e.seq) });
    const es = MockEventSource.instances.at(-1)!;
    es.emit('node', ev(1));
    es.emit('node', ev(1));
    es.emit('node', ev(2));
    expect(got).toEqual([1, 2]);
    dispose();
  });

  it('terminal 到达后自动关闭', () => {
    const onTerminal = vi.fn();
    const dispose = subscribeRunEvents({ runId: 'run-1', onEvent: () => {}, onTerminal });
    const es = MockEventSource.instances.at(-1)!;
    es.emit('node', ev(1));
    es.emit('node', ev(2, true));
    expect(onTerminal).toHaveBeenCalledTimes(1);
    expect(es.closed).toBe(true);
    dispose();
  });

  it('A4: dispose 关闭连接', () => {
    const dispose = subscribeRunEvents({ runId: 'run-1', onEvent: () => {} });
    const es = MockEventSource.instances.at(-1)!;
    dispose();
    expect(es.closed).toBe(true);
  });

  it('A2: 断线重连 URL 带 lastEventId', () => {
    vi.useFakeTimers();
    const dispose = subscribeRunEvents({ runId: 'run-1', onEvent: () => {} });
    const first = MockEventSource.instances.at(-1)!;
    expect(first.url).not.toContain('lastEventId');
    first.emit('node', ev(5));
    first.error();
    vi.advanceTimersByTime(1000);
    const second = MockEventSource.instances.at(-1)!;
    expect(second).not.toBe(first);
    expect(second.url).toContain('lastEventId=5');
    dispose();
  });
});
