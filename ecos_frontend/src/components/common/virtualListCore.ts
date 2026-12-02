/**
 * 列表虚拟化（T-6.9，2026-12-01；REQ-D8）——固定行高窗口化。
 *
 * <p><b>为什么手写</b>：仓内无 react-window/virtualizer 依赖（不引新包，前端规范 §十收口）。
 * 固定行高（{@code rowHeight}）+ 容器滚动位（{@code scrollTop}）⇒ 只渲染可见窗口 + overscan。</p>
 *
 * <p><b>A1 大数据量滚动流畅</b>：DOM 节点数恒定 ≈ visibleCount + 2×overscan，
 * 与数据量无关（10 万行同样只渲染几十行）。</p>
 *
 * <p>纯逻辑（{@link computeWindow}）独立可测；React 组件只做绑定。</p>
 *
 * @license Apache-2.0
 */
export interface WindowSpec {
  /** 起始索引（含，已按 0 下界收缩） */
  start: number;
  /** 结束索引（不含，已按 total 上界收缩） */
  end: number;
  /** 顶部占位高度（px） */
  padTop: number;
  /** 底部占位高度（px） */
  padBottom: number;
}

/**
 * 计算可见窗口。
 *
 * @param total       总条数
 * @param rowHeight   固定行高（px，必须 > 0）
 * @param viewportH   容器可视高度（px）
 * @param scrollTop   滚动位（px，越界自动收缩）
 * @param overscan    上下各多渲染的行数（默认 5）
 */
export function computeWindow(
  total: number,
  rowHeight: number,
  viewportH: number,
  scrollTop: number,
  overscan: number = 5
): WindowSpec {
  if (rowHeight <= 0) {
    throw new Error("rowHeight 必须 > 0");
  }
  const n = Math.max(0, Math.floor(total));
  if (n === 0) {
    return { start: 0, end: 0, padTop: 0, padBottom: 0 };
  }
  const vh = Math.max(0, viewportH);
  const st = Math.min(Math.max(0, scrollTop), Math.max(0, n * rowHeight - vh));
  const first = Math.floor(st / rowHeight);
  const visible = Math.ceil(vh / rowHeight) + 1;
  const os = Math.max(0, Math.floor(overscan));
  const start = Math.max(0, first - os);
  const end = Math.min(n, first + visible + os);
  return {
    start,
    end,
    padTop: start * rowHeight,
    padBottom: (n - end) * rowHeight,
  };
}

/** 滚动到指定行所需的 scrollTop（行顶对齐）。 */
export function scrollTopForIndex(index: number, rowHeight: number): number {
  return Math.max(0, Math.floor(index)) * Math.max(0, rowHeight);
}
