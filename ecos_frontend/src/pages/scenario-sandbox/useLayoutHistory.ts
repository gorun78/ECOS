import { useCallback, useRef, useState } from "react";

/**
 * 布局历史栈（T-6.5，2026-12-01；REQ-D9）——画布撤销/重做。
 *
 * <p><b>A1 与保存兼容</b>：历史只快照 nodes+edges；undo/redo 恢复快照后由调用方
 * 置 dirtyLayout（既有 2s debounce 保存链不变——乐观锁版本比对仍走 blueprint_version）。</p>
 *
 * <p><b>纪律</b>：</p>
 * <ul>
 *   <li>快照上限 {@code maxDepth}（默认 50），超出丢最旧；</li>
 *   <li>新编辑会清空 redo 栈（线性历史，与编辑器惯例一致）；</li>
 *   <li>内容等价比对（JSON）防「无变化也入栈」；</li>
 *   <li>栈内只存序列化快照（禁存 React 引用，防泄漏）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
export interface LayoutSnapshot {
  nodes: unknown;
  edges: unknown;
}

export interface LayoutHistory {
  canUndo: boolean;
  canRedo: boolean;
  /** 编辑前调用：把「编辑前的状态」压入 undo 栈并清空 redo。 */
  push: (s: LayoutSnapshot) => void;
  /** 撤销：返回上一个快照（调用方负责应用）；无历史返回 null。 */
  undo: (current: LayoutSnapshot) => LayoutSnapshot | null;
  /** 重做：返回下一个快照；无历史返回 null。 */
  redo: (current: LayoutSnapshot) => LayoutSnapshot | null;
  clear: () => void;
  depth: number;
}

const MAX_DEFAULT = 50;

/** 纯逻辑历史栈（可单测；hook 只做 React 绑定）。 */
export class LayoutHistoryCore {
  private undoStack: LayoutSnapshot[] = [];
  private redoStack: LayoutSnapshot[] = [];
  private lastSerialized = "";
  constructor(private readonly maxDepth: number) {}

  private ser(s: LayoutSnapshot): string {
    return JSON.stringify({ n: s.nodes, e: s.edges });
  }

  push(s: LayoutSnapshot): boolean {
    const cur = this.ser(s);
    if (cur === this.lastSerialized) {
      return false;
    }
    this.lastSerialized = cur;
    this.undoStack.push(s);
    if (this.undoStack.length > this.maxDepth) {
      this.undoStack.shift();
    }
    this.redoStack = [];
    return true;
  }

  undo(current: LayoutSnapshot): LayoutSnapshot | null {
    const prev = this.undoStack.pop();
    if (!prev) {
      return null;
    }
    this.redoStack.push(current);
    this.lastSerialized = this.ser(prev);
    return prev;
  }

  redo(current: LayoutSnapshot): LayoutSnapshot | null {
    const next = this.redoStack.pop();
    if (!next) {
      return null;
    }
    this.undoStack.push(current);
    this.lastSerialized = this.ser(next);
    return next;
  }

  clear(): void {
    this.undoStack = [];
    this.redoStack = [];
    this.lastSerialized = "";
  }

  get canUndo(): boolean {
    return this.undoStack.length > 0;
  }

  get canRedo(): boolean {
    return this.redoStack.length > 0;
  }

  get depth(): number {
    return this.undoStack.length;
  }
}

export function useLayoutHistory(maxDepth: number = MAX_DEFAULT): LayoutHistory {
  const coreRef = useRef<LayoutHistoryCore | null>(null);
  const [tick, setTick] = useState(0);
  if (coreRef.current === null) {
    coreRef.current = new LayoutHistoryCore(maxDepth);
  }
  const core = coreRef.current;

  const push = useCallback(
    (s: LayoutSnapshot) => {
      if (core.push(s)) {
        setTick((t) => t + 1);
      }
    },
    [core]
  );

  const undo = useCallback(
    (current: LayoutSnapshot): LayoutSnapshot | null => {
      const r = core.undo(current);
      if (r) {
        setTick((t) => t + 1);
      }
      return r;
    },
    [core]
  );

  const redo = useCallback(
    (current: LayoutSnapshot): LayoutSnapshot | null => {
      const r = core.redo(current);
      if (r) {
        setTick((t) => t + 1);
      }
      return r;
    },
    [core]
  );

  const clear = useCallback(() => {
    core.clear();
    setTick((t) => t + 1);
  }, [core]);

  void tick;
  return {
    canUndo: core.canUndo,
    canRedo: core.canRedo,
    push,
    undo,
    redo,
    clear,
    depth: core.depth,
  };
}

// ── 节点评论（A2）────────────────────────────────────────────

/** 单条评论。 */
export interface SdNodeComment {
  id: string;
  author: string;
  content: string;
  createdAt: string;
}

/**
 * 追加一条评论（不可变）：返回新数组；空内容抛错（禁空评论）。
 * 评论随节点 data 持久化（layout_json 全量保存 → 评论天然随保存留痕）。
 */
export function appendComment(
  existing: SdNodeComment[] | undefined,
  author: string,
  content: string,
  nowIso: string = new Date().toISOString()
): SdNodeComment[] {
  const text = (content ?? "").trim();
  if (!text) {
    throw new Error("评论内容不能为空");
  }
  const list = existing ? [...existing] : [];
  list.push({
    id: `cmt-${Math.random().toString(36).slice(2, 10)}`,
    author: (author ?? "").trim() || "anonymous",
    content: text,
    createdAt: nowIso,
  });
  return list;
}
