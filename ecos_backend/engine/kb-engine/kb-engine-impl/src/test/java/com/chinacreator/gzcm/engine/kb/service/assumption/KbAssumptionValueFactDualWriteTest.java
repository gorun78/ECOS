package com.chinacreator.gzcm.engine.kb.service.assumption;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * E39 回归门禁（2026-11-28 DIKCW 演练实证）：假设数值事实<b>必须双写</b>。
 *
 * <p><b>缺陷背景</b>：V177 把情景假设拆成「定义态主表 {@code ecos_kb_assumption}」+
 * 「数值事实子表 {@code ecos_dw.ecos_kb_assumption_value}」，两者以 {@code value_ref} 弱关联。
 * 但创建路径只写了主表 {@code value} 列——<b>子表恒零行、{@code value_ref} 恒 NULL</b>，
 * 拆表设计事实上只落了一半。演练实测：建完假设后
 * {@code SELECT count(*) FROM ecos_dw.ecos_kb_assumption_value} = 0。
 * 凡按引用读值的下游（报表/口径核对/审计回放）都会读到空。</p>
 *
 * <p>钉三件事：① 有数值的假设创建后，store 收到 {@code insertValueFact} 调用且带原始值；
 * ② 纯定性假设（value=null）<b>不得</b>触发子表写入（子表 value 列 NOT NULL，硬写会炸）；
 * ③ 子表行与主表行按 id 关联，供后续回填 value_ref。</p>
 */
class KbAssumptionValueFactDualWriteTest {

    /** 记录调用顺序与载荷的 fake（验证「双写已成对发生」而非只看主表）。 */
    private static class RecordingStore implements KbAssumptionStore {
        final List<String> calls = new ArrayList<>();
        final List<KbAssumptionDO> inserted = new ArrayList<>();
        final List<KbAssumptionDO> valueFacts = new ArrayList<>();

        @Override public List<KbAssumptionDO> query(String s, String m, String st) { return List.of(); }
        @Override public KbAssumptionDO findLatestByKey(String k) { return null; }
        @Override public KbAssumptionDO findById(String id) { return null; }

        @Override public void insert(KbAssumptionDO row) {
            calls.add("insert");
            inserted.add(row);
        }

        @Override public void insertValueFact(KbAssumptionDO row) {
            calls.add("insertValueFact");
            valueFacts.add(row);
        }
    }

    private static KbAssumptionDO amountAssumption() {
        KbAssumptionDO d = new KbAssumptionDO();
        d.setScenarioType("BASE");
        d.setMetricCode("payment_amount");
        d.setValueType("AMOUNT");
        d.setValue(new BigDecimal("3864000.0000"));
        d.setValueSemantic("ABSOLUTE");
        d.setValidFrom("2025-01");
        d.setValidTo("2025-12");
        d.setReason("E39 门禁：有数值的假设必须双写子表");
        return d;
    }

    @Test
    @DisplayName("有数值假设：主表 + 数值事实子表成对写入，且子表载荷带主表 id 与原值")
    void valueBearingAssumptionWritesBothTables() {
        RecordingStore store = new RecordingStore();
        KbAssumptionService svc = new KbAssumptionService(store);

        KbAssumptionDO out = svc.create(amountAssumption(), "drill-agent");

        assertEquals(List.of("insert", "insertValueFact"), store.calls,
                "必须是「先主表后子表」的成对写入，顺序不可反（先子表后主表会留悬空引用）");
        assertNotNull(out.getId(), "主表行必须有 id");
        assertEquals(1, store.valueFacts.size(), "子表恰好写一行");
        KbAssumptionDO fact = store.valueFacts.get(0);
        assertEquals(out.getId(), fact.getId(), "子表载荷携带同一主表行（供 value_ref 反向关联）");
        assertEquals(0, new BigDecimal("3864000.0000").compareTo(fact.getValue()),
                "子表数值必须与创建入参一致（精度不丢）");
        assertEquals("AMOUNT", fact.getValueType(), "子表 value_type 必须冗余落库（单位自证）");
    }

    @Test
    @DisplayName("纯定性假设（value=null）：不得触发子表写入（子表 value NOT NULL，硬写会炸）")
    void qualitativeAssumptionSkipsValueFact() {
        RecordingStore store = new RecordingStore();
        KbAssumptionService svc = new KbAssumptionService(store);

        KbAssumptionDO in = new KbAssumptionDO();
        in.setScenarioType("BASE");
        in.setMetricCode("policy_window");
        in.setValueType("DAYS");
        in.setValue(null);                      // 定性假设：无值
        in.setReason("E39 门禁：定性假设不写子表");
        svc.create(in, "drill-agent");

        assertEquals(List.of("insert"), store.calls,
                "无 value 的假设只能写主表——子表 value 列 NOT NULL，硬写会 500");
        assertTrue(store.valueFacts.isEmpty(), "子表零行是合法态（主表 value_ref 保持 NULL）");
        assertNull(in.getValueRef(), "无值时 value_ref 必须为 null，不得指向不存在的行");
    }

    @Test
    @DisplayName("内存 fake 的默认 insertValueFact 为空实现（状态机单测不依赖子表）")
    void defaultStoreImplIsNoOp() {
        KbAssumptionStore bare = new KbAssumptionStore() {
            @Override public List<KbAssumptionDO> query(String s, String m, String st) { return List.of(); }
            @Override public KbAssumptionDO findLatestByKey(String k) { return null; }
            @Override public KbAssumptionDO findById(String id) { return null; }
            @Override public void insert(KbAssumptionDO row) { }
        };
        // 默认方法是空实现：不抛异常即通过（生产实现 JdbcAssumptionStore 覆盖它真写）
        bare.insertValueFact(amountAssumption());
    }
}
