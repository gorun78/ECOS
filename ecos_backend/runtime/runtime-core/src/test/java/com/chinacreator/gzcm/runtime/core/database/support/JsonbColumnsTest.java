package com.chinacreator.gzcm.runtime.core.database.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #22 回归门禁（2026-11-28）：PG jsonb 包裹解包。
 *
 * <p><b>缺陷背景</b>：{@code JdbcTemplate} 读 jsonb 列下发 pgjdbc {@code PGobject}，
 * Jackson 序列化成 {@code {"type":"jsonb","value":"<json>"}}。sysman 建映射后回显
 * 该包裹、调用方再透传 → ontology/kb 按原生数组解析失败（MAPPING_INVALID）。</p>
 *
 * <p>锁定四类语义：</p>
 * <ol>
 *   <li>严格包裹（type=jsonb 且 value 为 String）→ 解析成真对象/数组；</li>
 *   <li>业务对象恰好含 type/value 但 type≠jsonb → 原样返回（防误伤）；</li>
 *   <li>value 非 String / 解析失败 → 原样返回（保留证据，不抛）；</li>
 *   <li>标量/普通 Map/List 列 → 原样返回。</li>
 * </ol>
 */
@DisplayName("#22：jsonb 包裹解包")
class JsonbColumnsTest {

    @Test
    @DisplayName("严格包裹 → 解成数组（fieldMappings 的典型形态）")
    void unwrapsJsonbArrayWrapper() {
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("type", "jsonb");
        wrapper.put("value", "[{\"source\":\"contract_no\",\"target\":\"project_code\"}]");

        Object unwrapped = JsonbColumns.unwrapValue(wrapper);

        assertTrue(unwrapped instanceof List, "应解成 List，而非保留包裹");
        List<?> list = (List<?>) unwrapped;
        assertEquals(1, list.size());
        assertEquals("contract_no", ((Map<?, ?>) list.get(0)).get("source"));
    }

    @Test
    @DisplayName("严格包裹 → 解成对象")
    void unwrapsJsonbObjectWrapper() {
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("type", "jsonb");
        wrapper.put("value", "{\"a\":1}");

        Object unwrapped = JsonbColumns.unwrapValue(wrapper);

        assertTrue(unwrapped instanceof Map);
        assertEquals(1, ((Map<?, ?>) unwrapped).get("a"));
    }

    @Test
    @DisplayName("业务对象 type≠jsonb ⇒ 不误伤")
    void doesNotTouchBusinessObjectWithTypeKey() {
        Map<String, Object> business = new LinkedHashMap<>();
        business.put("type", "MASK");
        business.put("value", "xxx");

        assertSame(business, JsonbColumns.unwrapValue(business),
                "type 非 jsonb 的业务对象必须原样返回");
    }

    @Test
    @DisplayName("包裹但 value 非法 JSON ⇒ 原样返回（不抛）")
    void keepsWrapperWhenJsonInvalid() {
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("type", "jsonb");
        wrapper.put("value", "{not-json");

        assertSame(wrapper, JsonbColumns.unwrapValue(wrapper));
    }

    @Test
    @DisplayName("标量列原样透传；null 入参返回 null")
    void passesThroughScalarsAndNull() {
        assertEquals("abc", JsonbColumns.unwrapValue("abc"));
        assertEquals(42, JsonbColumns.unwrapValue(42));
        assertNull(JsonbColumns.unwrapValue(null));
        assertNull(JsonbColumns.unwrapRow(null));
    }

    @Test
    @DisplayName("多行多列批量解包（只改 jsonb 列，其他列保持原值）")
    void unwrapRowsHandlesMixedColumns() {
        Map<String, Object> jsonbWrapper = new LinkedHashMap<>();
        jsonbWrapper.put("type", "jsonb");
        jsonbWrapper.put("value", "[]");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "m1");
        row.put("field_mappings", jsonbWrapper);
        row.put("entity_code", "ent2_project");

        Map<String, Object> out = JsonbColumns.unwrapRows(List.of(row)).get(0);

        assertEquals("m1", out.get("id"));
        assertEquals("ent2_project", out.get("entity_code"));
        assertTrue(out.get("field_mappings") instanceof List, "field_mappings 应已解包");
    }

    /**
     * PGobject 行为替身（纯自建，不依赖 pgjdbc）：类名以 {@code PGobject} 结尾 +
     * 具备 {@code getValue()}，与 {@link JsonbColumns} 的识别口径一致。
     */
    public static class FakePGobject {
        private String value;

        public FakePGobject(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }
    }

    /** 反射识别按 {@code endsWith("PGobject")}，故用内部类名后缀精确命中。 */
    private static Object fakeJsonbObject(String json) {
        return new FakePGobject(json);
    }

    @Test
    @DisplayName("PGobject(jsonb) ⇒ 解成对象（#22 实测 sysman GET 走的是这条）")
    void unwrapsPgObject() {
        Object pg = fakeJsonbObject(
                "{\"status\":\"ACTIVE\",\"fieldMappings\":[{\"source\":\"a\",\"target\":\"b\"}]}");

        Object unwrapped = JsonbColumns.unwrapValue(pg);

        assertTrue(unwrapped instanceof Map, "PGobject jsonb 应解成 Map，而非原样透传");
        Map<?, ?> m = (Map<?, ?>) unwrapped;
        assertEquals("ACTIVE", m.get("status"));
        assertTrue(m.get("fieldMappings") instanceof List, "#22：fieldMappings 必须是原生数组");
    }

    @Test
    @DisplayName("PGobject 非 JSON 文本 ⇒ 原样返回")
    void keepsNonJsonPgObject() {
        Object pg = fakeJsonbObject("hello");
        assertSame(pg, JsonbColumns.unwrapValue(pg));
    }
}
