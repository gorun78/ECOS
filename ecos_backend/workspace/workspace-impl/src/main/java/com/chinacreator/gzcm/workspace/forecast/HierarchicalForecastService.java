package com.chinacreator.gzcm.workspace.forecast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分层预测 + 人工覆盖 + 外部数据（T-6.6，2026-12-01；REQ-D5）。
 *
 * <p><b>分层</b>（A1）：基线层 = 线性趋势（最小二乘）；残差层 = 外部数据点修正；
 * 人工层 = 覆盖值（最高优先级）。预测值 = 覆盖 ? 覆盖 : (基线 + 外部修正)。</p>
 *
 * <p><b>精度基线</b>（A1）：对历史序列做留一预测，报 MAE 与 RMSE，与「朴素基线
 * （取上一期值）」同窗对比，返回 delta（accuracy 可证）。</p>
 *
 * <p><b>覆盖留痕</b>（A2）：覆盖 = (index, by, reason, originalValue, newValue, at)，
 * 覆盖不可静默抹除（listOverrides 全量可查）；同 index 再覆盖追加而非替换。</p>
 *
 * @license Apache-2.0
 */
public class HierarchicalForecastService {

    /** 一次覆盖记录。 */
    public record Override(int index, String by, String reason, double originalValue,
                           double newValue, long at) {
    }

    /** 预测结果（逐期）。 */
    public record Point(int index, double base, double external, Double overrideValue, double finalValue) {
    }

    private final List<Override> overrides = new ArrayList<>();
    private final List<Map<String, Object>> externalPoints = new ArrayList<>();

    /** 外部数据接入：注入 (index, delta) 修正（可为负）。 */
    public synchronized void addExternalPoint(int index, double delta, String source) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("index", index);
        p.put("delta", delta);
        p.put("source", source == null ? "" : source);
        externalPoints.add(p);
    }

    /** 外部数据清空（重新接入前）。 */
    public synchronized void clearExternal() {
        externalPoints.clear();
    }

    /** 人工覆盖（A2 留痕）：同 index 追加记录（不替换历史），生效值取最后一条。 */
    public synchronized Override override(int index, double newValue, String by, String reason, double originalValue) {
        Override o = new Override(index, by == null ? "" : by,
                reason == null ? "" : reason, originalValue, newValue, System.currentTimeMillis());
        overrides.add(o);
        return o;
    }

    /** 覆盖全量（A2 可查）。 */
    public synchronized List<Override> listOverrides() {
        return List.copyOf(overrides);
    }

    /**
     * 预测（A1 分层）。
     *
     * @param history 历史序列（按时间序，至少 2 点）
     * @param horizon 预测期数（从 history.size() 起）
     */
    public synchronized List<Point> forecast(double[] history, int horizon) {
        if (history == null || history.length < 2 || horizon <= 0) {
            throw new IllegalArgumentException("history 至少 2 点且 horizon>0");
        }
        double[] trend = linearTrend(history);
        List<Point> out = new ArrayList<>(horizon);
        for (int i = 0; i < horizon; i++) {
            int idx = history.length + i;
            double base = trend[0] + trend[1] * idx;
            double ext = externalDelta(idx);
            Double ov = lastOverride(idx);
            double fin = ov != null ? ov : base + ext;
            out.add(new Point(idx, round(base), round(ext), ov == null ? null : round(ov), round(fin)));
        }
        return out;
    }

    /**
     * 精度对比（A1 可证）：留一法逐点预测 vs 朴素基线（上一期值）。
     *
     * @return {mae, rmse, baselineMae, baselineRmse, betterThanBaseline}
     */
    public static Map<String, Object> backtest(double[] history) {
        if (history == null || history.length < 3) {
            throw new IllegalArgumentException("backtest 需要至少 3 点");
        }
        double sumAbs = 0, sumSq = 0, baseAbs = 0, baseSq = 0;
        int n = 0;
        for (int i = 2; i < history.length; i++) {
            double[] part = java.util.Arrays.copyOfRange(history, 0, i);
            double[] tr = linearTrend(part);
            double pred = tr[0] + tr[1] * i;
            double truth = history[i];
            double naive = history[i - 1];
            sumAbs += Math.abs(pred - truth);
            sumSq += (pred - truth) * (pred - truth);
            baseAbs += Math.abs(naive - truth);
            baseSq += (naive - truth) * (naive - truth);
            n++;
        }
        double mae = sumAbs / n, rmse = Math.sqrt(sumSq / n);
        double bMae = baseAbs / n, bRmse = Math.sqrt(baseSq / n);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mae", round(mae));
        m.put("rmse", round(rmse));
        m.put("baselineMae", round(bMae));
        m.put("baselineRmse", round(bRmse));
        m.put("betterThanBaseline", mae <= bMae);
        return m;
    }

    /** 最小二乘趋势（y = a + b*x）。 */
    static double[] linearTrend(double[] y) {
        int n = y.length;
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (int i = 0; i < n; i++) {
            sx += i;
            sy += y[i];
            sxx += (double) i * i;
            sxy += (double) i * y[i];
        }
        double denom = n * sxx - sx * sx;
        if (denom == 0) {
            return new double[]{sy / n, 0};
        }
        double b = (n * sxy - sx * sy) / denom;
        double a = (sy - b * sx) / n;
        return new double[]{a, b};
    }

    private double externalDelta(int index) {
        double d = 0;
        for (Map<String, Object> p : externalPoints) {
            if (((Number) p.get("index")).intValue() == index) {
                d += ((Number) p.get("delta")).doubleValue();
            }
        }
        return d;
    }

    private Double lastOverride(int index) {
        Double v = null;
        for (Override o : overrides) {
            if (o.index() == index) {
                v = o.newValue();
            }
        }
        return v;
    }

    private static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
