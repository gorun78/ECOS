package com.chinacreator.gzcm.workspace.forecast;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-6.6（2026-12-01）验收：分层预测 + 人工覆盖 + 外部数据。
 *
 * <p>A1 通过精度基线（留一 MAE/RMSE ≤ 朴素基线）；A2 覆盖留痕（全量可查、追加不替换、生效取最后一条）。</p>
 */
class HierarchicalForecastServiceTest {

    private final HierarchicalForecastService s = new HierarchicalForecastService();

    @Test
    @DisplayName("T-6.6-A1: 线性序列上分层预测贴合趋势且优于朴素基线")
    void forecastBeatsBaseline() {
        double[] history = {10, 20, 30, 40, 50, 60};
        Map<String, Object> bt = HierarchicalForecastService.backtest(history);
        assertEquals(true, bt.get("betterThanBaseline"),
                "严格线性序列上线性趋势必须不劣于朴素基线: " + bt);
        double mae = ((Number) bt.get("mae")).doubleValue();
        assertTrue(mae < 0.01, "严格线性序列 MAE 应趋 0，实际=" + mae);

        List<HierarchicalForecastService.Point> pts = s.forecast(history, 2);
        assertEquals(2, pts.size());
        assertEquals(70.0, pts.get(0).finalValue(), 0.01, "第 7 期应 ≈70");
        assertEquals(80.0, pts.get(1).finalValue(), 0.01, "第 8 期应 ≈80");
    }

    @Test
    @DisplayName("T-6.6: 外部数据点修正基线")
    void externalDataAdjusts() {
        double[] history = {10, 20, 30};
        s.addExternalPoint(3, 5.0, "crm-weekly");
        s.addExternalPoint(3, 2.0, "campaign");
        List<HierarchicalForecastService.Point> pts = s.forecast(history, 1);
        assertEquals(7.0, pts.get(0).external(), 0.001, "两个来源的 delta 累加 = 7");
        assertEquals(40.0 + 7.0, pts.get(0).finalValue(), 0.01, "基线 40 + 外部 7");
    }

    @Test
    @DisplayName("T-6.6-A2: 人工覆盖留痕（全量可查、追加不替换、生效取最后、highest 优先级）")
    void overrideTraceable() {
        double[] history = {10, 20, 30};
        s.override(3, 39.0, "alice", "考虑促销", 40.0);
        s.override(3, 38.0, "bob", "修订", 39.0);
        assertEquals(2, s.listOverrides().size(), "两次覆盖都必须留痕（追加不替换）");
        List<HierarchicalForecastService.Point> pts = s.forecast(history, 1);
        assertEquals(38.0, pts.get(0).finalValue(), 0.01, "生效值取最后一条覆盖");
        assertEquals(38.0, pts.get(0).overrideValue(), 0.01);
        // 覆盖优先于外部
        s.addExternalPoint(3, 100.0, "huge");
        assertEquals(38.0, s.forecast(history, 1).get(0).finalValue(), 0.01,
                "人工覆盖必须压过外部修正（最高优先级）");
    }

    @Test
    @DisplayName("T-6.6: 覆盖记录字段完整（by/reason/original/new/at）")
    void overrideRecordFields() {
        var o = s.override(5, 99.0, "carol", "季度调整", 88.0);
        assertEquals(5, o.index());
        assertEquals("carol", o.by());
        assertEquals("季度调整", o.reason());
        assertEquals(88.0, o.originalValue(), 0.001);
        assertEquals(99.0, o.newValue(), 0.001);
        assertTrue(o.at() > 0);
    }

    @Test
    @DisplayName("T-6.6: 非法入参拒绝（history<2 / horizon<=0 / backtest<3）")
    void invalidArgs() {
        assertThrows(IllegalArgumentException.class, () -> s.forecast(new double[]{1}, 1));
        assertThrows(IllegalArgumentException.class, () -> s.forecast(new double[]{1, 2}, 0));
        assertThrows(IllegalArgumentException.class, () -> HierarchicalForecastService.backtest(new double[]{1, 2}));
    }
}
