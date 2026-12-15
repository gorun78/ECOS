package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FrameOpsTest — ETL 算子整理一期：配置化帧变换内核验收。
 *
 * <p>覆盖五类算子（FILTER/SELECT/AGGREGATE/DISTINCT/SORT）的正例、边界与反例：
 * 类型归一（Integer/Long/BigDecimal 混比）、null 语义、空输入、非法配置点名报错。
 */
@DisplayName("ETL 算子整理一期：FrameOps 内核")
class FrameOpsTest {

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    // ==================== FILTER ====================

    @Test
    @DisplayName("FILTER：数值比较跨类型（Integer vs BigDecimal 字面量）不再类型不匹配")
    void filterNumericComparisonAcrossTypes() {
        List<Map<String, Object>> rows = List.of(
                row("id", 1, "amount", 50),
                row("id", 2, "amount", 150L),
                row("id", 3, "amount", new BigDecimal("99.5")),
                row("id", 4, "amount", new BigDecimal("100")));
        // 整数 50/150L 与 BigDecimal 99.5/100 同场比较；99.5 >= 99.5 含等号
        List<Map<String, Object>> out = FrameOps.filter(rows, "amount >= 99.5");
        assertEquals(3, out.size(), "99.5/100/150 应通过（Integer/Long/BigDecimal 混比）;实际=" + out);
        assertEquals(List.of(2, 3, 4), out.stream().map(r -> r.get("id")).toList());
        assertEquals(2, FrameOps.filter(rows, "amount >= 100").size(), "100/150 通过，99.5 不通过");
    }

    @Test
    @DisplayName("FILTER：and/or/not/括号 + like + is null")
    void filterBooleanGrammar() {
        List<Map<String, Object>> rows = List.of(
                row("name", "Alice", "status", "PAID", "note", null),
                row("name", "Bob", "status", "PAID", "note", "x"),
                row("name", "Cathy", "status", "NEW", "note", null));
        assertEquals(1, FrameOps.filter(rows, "status = 'PAID' and note is null").size(),
                "仅 Alice（PAID 且 note 为空）");
        assertEquals(2, FrameOps.filter(rows, "name like 'A%' or name like 'C%'").size());
        assertEquals(1, FrameOps.filter(rows, "not (status = 'PAID')").size());
        assertEquals(2, FrameOps.filter(rows, "not note is not null").size(), "Alice/Cathy 的 note 为空");
    }

    @Test
    @DisplayName("FILTER 反例：空表达式 / 语法错误 / 非法尾部 → ValidationException 且点名 condition")
    void filterRejectsBadExpression() {
        List<Map<String, Object>> rows = List.of(row("id", 1));
        assertThrows(ValidationException.class, () -> FrameOps.filter(rows, " "));
        ValidationException e = assertThrows(ValidationException.class, () -> FrameOps.filter(rows, "id ="));
        assertTrue(e.getMessage().contains("condition"), "消息应点名 condition: " + e.getMessage());
        assertThrows(ValidationException.class, () -> FrameOps.filter(rows, "id = 1 and"));
        assertThrows(ValidationException.class, () -> FrameOps.filter(rows, "( id = 1"));
        assertThrows(ValidationException.class, () -> FrameOps.filter(rows, "id == 1"));
    }

    // ==================== SELECT ====================

    @Test
    @DisplayName("SELECT：列裁剪 + alias=src 改名 + 常量列；空配置透传")
    void selectProjection() {
        List<Map<String, Object>> rows = List.of(row("id", 1, "name", "a", "internal", "x"));
        List<Map<String, Object>> out = FrameOps.select(rows, List.of("id", "display=name"));
        assertEquals(List.of("id", "display"), List.copyOf(out.get(0).keySet()));
        assertEquals("a", out.get(0).get("display"));

        List<Map<String, Object>> withConst = FrameOps.select(rows,
                List.of(Map.of("alias", "src", "value", "crm"), "id"));
        assertEquals("crm", withConst.get(0).get("src"));

        // 空配置 = 原样透传（引用同一个列表，零拷贝）
        assertTrue(FrameOps.select(rows, null) == rows);
    }

    @Test
    @DisplayName("SELECT 反例：对象列缺 alias → 报 columns")
    void selectRejectsAliaslessObject() {
        List<Map<String, Object>> rows = List.of(row("id", 1));
        ValidationException e = assertThrows(ValidationException.class,
                () -> FrameOps.select(rows, List.of(Map.of("source", "id"))));
        assertTrue(e.getMessage().contains("columns"), "消息应点名 columns: " + e.getMessage());
    }

    // ==================== AGGREGATE ====================

    @Test
    @DisplayName("AGGREGATE：分组 count/sum/avg/min/max；整数和保持整数形状")
    void aggregateGrouped() {
        List<Map<String, Object>> rows = List.of(
                row("region", "north", "amount", 10L),
                row("region", "north", "amount", 20L),
                row("region", "south", "amount", 5L));
        List<Map<String, Object>> out = FrameOps.aggregate(rows, List.of("region"), List.of(
                Map.of("fn", "count", "alias", "cnt"),
                Map.of("fn", "sum", "column", "amount", "alias", "total"),
                Map.of("fn", "avg", "column", "amount", "alias", "mean"),
                Map.of("fn", "min", "column", "amount", "alias", "lo"),
                Map.of("fn", "max", "column", "amount", "alias", "hi")));
        assertEquals(2, out.size());
        Map<String, Object> north = out.stream().filter(r -> "north".equals(r.get("region"))).findFirst().orElseThrow();
        assertEquals(2L, north.get("cnt"));
        assertEquals(new BigDecimal("30"), north.get("total"));
        assertEquals(0, new BigDecimal("15").compareTo((BigDecimal) north.get("mean")));
        assertEquals(10L, north.get("lo"));
        assertEquals(20L, north.get("hi"));
    }

    @Test
    @DisplayName("AGGREGATE：无 groupBy + 空输入 → 仍产一行 count=0")
    void aggregateWholeTableOnEmptyInput() {
        List<Map<String, Object>> out = FrameOps.aggregate(List.of(), null,
                List.of(Map.of("fn", "count", "alias", "cnt")));
        assertEquals(1, out.size());
        assertEquals(0L, out.get(0).get("cnt"));
    }

    @Test
    @DisplayName("AGGREGATE 反例：无名指标 / 非法函数 / sum 缺 column → 报 aggregates")
    void aggregateRejectsBadSpec() {
        List<Map<String, Object>> rows = List.of(row("x", 1));
        assertTrue(assertThrows(ValidationException.class,
                () -> FrameOps.aggregate(rows, null, List.of())).getMessage().contains("aggregates"));
        assertTrue(assertThrows(ValidationException.class,
                () -> FrameOps.aggregate(rows, null, List.of(Map.of("fn", "median", "column", "x"))))
                .getMessage().contains("aggregates"));
        assertTrue(assertThrows(ValidationException.class,
                () -> FrameOps.aggregate(rows, null, List.of(Map.of("fn", "sum"))))
                .getMessage().contains("aggregates"));
    }

    // ==================== DISTINCT ====================

    @Test
    @DisplayName("DISTINCT：按 keys 去重保留首行；空 keys = 整行去重；null 参与等值")
    void distinctByKeysAndWholeRow() {
        List<Map<String, Object>> rows = List.of(
                row("id", 1, "v", "a"),
                row("id", 1, "v", "b"),
                row("id", 2, "v", "a"),
                row("id", 2, "v", "a"));
        assertEquals(2, FrameOps.distinct(rows, List.of("id")).size());
        List<Map<String, Object>> whole = FrameOps.distinct(rows, null);
        assertEquals(3, whole.size(), "整行去重应合并重复的 (2,a)");
        assertEquals("a", whole.get(0).get("v"), "保留首行");

        List<Map<String, Object>> withNulls = List.of(row("k", null), row("k", null), row("k", "x"));
        assertEquals(2, FrameOps.distinct(withNulls, List.of("k")).size());
    }

    // ==================== SORT ====================

    @Test
    @DisplayName("SORT：多键排序（数值归一）；null 恒排最后；desc 反转但不影响 null 位置")
    void sortMultiKeyWithNullsLast() {
        List<Map<String, Object>> rows = List.of(
                row("g", "b", "n", 2),
                row("g", "a", "n", 10L),
                row("g", "a", "n", 2),
                row("g", "c", "n", null));
        List<Map<String, Object>> asc = FrameOps.sort(rows,
                List.of(Map.of("column", "g", "dir", "asc"), Map.of("column", "n", "dir", "asc")), null);
        assertEquals(List.of("a", "a", "b", "c"), asc.stream().map(r -> r.get("g")).toList());
        assertEquals(2, asc.get(0).get("n"));
        assertEquals(10L, asc.get(1).get("n"));

        List<Map<String, Object>> desc = FrameOps.sort(rows, List.of(Map.of("column", "n", "dir", "desc")), null);
        assertEquals(null, desc.get(desc.size() - 1).get("n"), "null 恒最后（desc 亦同）");
        assertEquals(10L, desc.get(0).get("n"));
    }

    @Test
    @DisplayName("SORT：接受 sortKeys 字符串形态 'amount desc, id'")
    void sortAcceptsStringForm() {
        List<Map<String, Object>> rows = List.of(
                row("id", 1, "amount", 5), row("id", 2, "amount", 9), row("id", 3, "amount", 9));
        List<Map<String, Object>> out = FrameOps.sort(rows, null, "amount desc, id");
        assertEquals(9, out.get(0).get("amount"));
        assertEquals(2, out.get(0).get("id"), "同 amount 时按 id asc 稳定");
    }

    @Test
    @DisplayName("SORT 反例：空排序配置 → 报 sortBy")
    void sortRejectsEmptySpec() {
        List<Map<String, Object>> rows = List.of(row("x", 1));
        assertTrue(assertThrows(ValidationException.class,
                () -> FrameOps.sort(rows, null, null)).getMessage().contains("sortBy"));
        assertTrue(assertThrows(ValidationException.class,
                () -> FrameOps.sort(rows, List.of(), null)).getMessage().contains("sortBy"));
    }

    // ==================== 公共语义 ====================

    @Test
    @DisplayName("like：% 任意串、_ 恰一字符、其余字符按字面转义（正则元字符不生效）")
    void likeSemantics() {
        assertTrue(FrameOps.likeMatch("Alice", "A%"));
        assertFalse(FrameOps.likeMatch("A", "A_"), "_ 须恰好一个字符");
        assertTrue(FrameOps.likeMatch("AB", "A_"));
        assertTrue(FrameOps.likeMatch("a.c", "a.c"), "点号按字面");
        assertFalse(FrameOps.likeMatch("abc", "a.c"), "点号不得当正则任意字符");
        assertTrue(FrameOps.likeMatch("x[1]", "x[1]"), "方括号按字面");
    }

    @Test
    @DisplayName("compare：null 参与比较恒 false（SQL 三值口径下 WHERE 过滤掉）")
    void compareNullIsFalse() {
        assertFalse(FrameOps.compare(null, "=", 1));
        assertFalse(FrameOps.compare(1, "=", null));
        assertFalse(FrameOps.compare(null, "!=", 1));
    }
}
