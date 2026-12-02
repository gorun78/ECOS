import { describe, expect, it } from "vitest";
import { computeWindow, scrollTopForIndex } from "../virtualListCore";

/**
 * T-6.9（2026-12-01）验收：列表虚拟化窗口计算（REQ-D8）。
 *
 * <p>A1 大数据量滚动流畅 = DOM 节点数恒定且与总量无关（结构性证明）。</p>
 */
describe("T-6.9 虚拟化窗口", () => {
  it("A1: 10 万行仅渲染窗口内几十行（节点数恒定与总量无关）", () => {
    const total = 100_000;
    const w = computeWindow(total, 32, 640, 320_000, 5);
    const rendered = w.end - w.start;
    // 可视 20 行 + overscan 10 + 边界 1 = ≤ 32
    expect(rendered).toBeLessThanOrEqual(32);
    expect(rendered).toBeGreaterThan(15);
    // 占位和 = 总高
    expect(w.padTop + rendered * 32 + w.padBottom).toBe(total * 32);
  });

  it("A1: 顶部/中部/底部滚动窗口正确", () => {
    const w0 = computeWindow(1000, 40, 400, 0, 2);
    expect(w0.start).toBe(0);
    expect(w0.padTop).toBe(0);
    expect(w0.end).toBe(10 + 1 + 2); // visible=ceil(400/40)+1=11，+overscan2

    const wm = computeWindow(1000, 40, 400, 4000, 0); // 第 100 行
    expect(wm.start).toBe(100);
    expect(wm.padTop).toBe(4000);

    const wEnd = computeWindow(1000, 40, 400, 999_999, 0); // 越界收缩到底
    expect(wEnd.end).toBe(1000);
    expect(wEnd.padBottom).toBe(0);
  });

  it("A1: 空列表与越界参数安全", () => {
    expect(computeWindow(0, 30, 500, 0)).toEqual({ start: 0, end: 0, padTop: 0, padBottom: 0 });
    const neg = computeWindow(-5, 30, 500, -100);
    expect(neg.end).toBe(0);
    expect(() => computeWindow(10, 0, 500, 0)).toThrow();
  });

  it("A1': scrollTopForIndex 行顶对齐", () => {
    expect(scrollTopForIndex(100, 32)).toBe(3200);
    expect(scrollTopForIndex(-3, 32)).toBe(0);
  });

  it("A1'': 窗口单调性（scrollTop 增则 start 不减）", () => {
    let prev = -1;
    for (let st = 0; st < 10_000; st += 500) {
      const w = computeWindow(10_000, 30, 600, st, 3);
      expect(w.start).toBeGreaterThanOrEqual(prev);
      prev = w.start;
    }
  });
});
