import { describe, expect, it } from "vitest";
import { LayoutHistoryCore, appendComment, type LayoutSnapshot } from "../useLayoutHistory";

/**
 * T-6.5（2026-12-01）验收：画布撤销/重做 + 节点评论。
 *
 * <p>A1 撤销重做与保存兼容（快照只含 nodes/edges、恢复后可继续走既有保存链）；
 * A2 评论追加不可变、空评论拒绝、随节点 data 持久化留痕。</p>
 */
const snap = (tag: string): LayoutSnapshot => ({ nodes: [{ id: tag }], edges: [] });

describe("T-6.5 撤销/重做历史栈", () => {
  it("A1: push→undo→redo 全链（含无变化防重入栈）", () => {
    const h = new LayoutHistoryCore(10);
    const s0 = snap("s0");
    const s1 = snap("s1");
    expect(h.push(s0)).toBe(true);
    expect(h.push(s0)).toBe(false); // 无变化，不入栈
    expect(h.depth).toBe(1);
    expect(h.canUndo).toBe(true);
    expect(h.undo(s1)).toEqual(s0);
    expect(h.canRedo).toBe(true);
    expect(h.redo(s0)).toEqual(s1);
    expect(h.canRedo).toBe(false);
  });

  it("A1: 新编辑清空 redo 栈（线性历史）", () => {
    const h = new LayoutHistoryCore(10);
    h.push(snap("a"));
    h.undo(snap("b"));
    expect(h.canRedo).toBe(true);
    h.push(snap("c"));
    expect(h.canRedo).toBe(false);
  });

  it("A1: 上限裁剪（超 maxDepth 丢最旧）", () => {
    const h = new LayoutHistoryCore(3);
    for (let i = 0; i < 5; i++) h.push(snap("v" + i));
    expect(h.depth).toBe(3);
  });

  it("A1: 空历史 undo/redo 返回 null（不伪装）", () => {
    const h = new LayoutHistoryCore(50);
    expect(h.undo(snap("x"))).toBeNull();
    expect(h.redo(snap("x"))).toBeNull();
  });
});

describe("T-6.5-A2 节点评论", () => {
  it("追加不可变且带作者/时间", () => {
    const c1 = appendComment(undefined, "alice", "第一条", "2026-12-01T00:00:00Z");
    expect(c1).toHaveLength(1);
    expect(c1[0].author).toBe("alice");
    expect(c1[0].createdAt).toBe("2026-12-01T00:00:00Z");
    const c2 = appendComment(c1, "bob", "第二条", "2026-12-01T00:01:00Z");
    expect(c2).toHaveLength(2);
    expect(c1).toHaveLength(1); // 原数组不可变（持久化快照不污染）
    expect(c2[1].content).toBe("第二条");
  });

  it("空评论拒绝；匿名作者兜底", () => {
    expect(() => appendComment([], "alice", "   ")).toThrow();
    const c = appendComment([], "", "ok");
    expect(c[0].author).toBe("anonymous");
  });

  it("评论可序列化（随 layout_json 保存兼容）", () => {
    const c = appendComment(undefined, "a", "留痕");
    const round = JSON.parse(JSON.stringify({ comments: c }));
    expect(round.comments[0].content).toBe("留痕");
  });
});
