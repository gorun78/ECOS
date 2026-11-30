package com.chinacreator.gzcm.runtime.core.database.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PG jsonb 列读取解包工具（#22 修复载体，2026-11-28）。
 *
 * <p><b>缺陷背景</b>：{@code JdbcTemplate.queryForList/queryForMap} 读 PG {@code jsonb}
 * 列时下发的是 pgjdbc {@code PGobject}，Jackson 将其序列化为
 * {@code {"type":"jsonb","value":"<json 文本>"}}——包裹层而非真对象。调用方把整条记录
 * 透传给下游（如 sysman 建映射 → ontology 消费）时，下游按原生数组/对象解析即失败。</p>
 *
 * <p><b>修复口径</b>：读面统一在 DAO 出口解包（写面不动——{@code ?::jsonb} 传参路径本来就对）。
 * 只解一层：{@code {"type":"jsonb","value":"..."}} → 解析 value 文本为对象/数组；
 * 不递归改写业务数据本身（业务对象若恰好含 type/value 键不得被误伤，判据要求
 * type 值严格等于 {@code "jsonb"} 且 value 为 String）。</p>
 *
 * <p><b>拿不到就原样返回</b>：解析失败不抛——保留原包裹更利于复现，抛异常会把
 * 「数据异常」伪装成「服务不可用」。</p>
 */
public final class JsonbColumns {

    private static final Logger log = LoggerFactory.getLogger(JsonbColumns.class);

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private JsonbColumns() {
    }

    /**
     * 解包单行内所有 jsonb 包裹列（原地不改入参，返回新 Map）。
     *
     * @param row JdbcTemplate 原始行（可含多个 jsonb 列）
     * @return 解包后的新行；null 入参返回 null
     */
    public static Map<String, Object> unwrapRow(Map<String, Object> row) {
        if (row == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>(row.size());
        for (Map.Entry<String, Object> e : row.entrySet()) {
            out.put(e.getKey(), unwrapValue(e.getValue()));
        }
        return out;
    }

    /** 解包批量行。 */
    public static List<Map<String, Object>> unwrapRows(List<Map<String, Object>> rows) {
        if (rows == null) {
            return null;
        }
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            out.add(unwrapRow(row));
        }
        return out;
    }

    /**
     * 解包单个值：三种形态都处理
     * <ol>
     *   <li><b>pgjdbc {@code PGobject}</b>（type=jsonb/json）——JdbcTemplate 读 jsonb 的原始形态，
     *       按其 {@code getValue()} 文本解析（#22 实测：sysman GET 走的正是这条；不做 getType 判等，
     *       因 PGobject 的 type 可能带 schema 前缀/大小写差异，统一按 value 是否为合法 JSON 兜底）；</li>
     *   <li>已序列化的 {@code {"type":"jsonb","value":"<text>"}} Map 包裹；</li>
     *   <li>其余一律原样返回。</li>
     * </ol>
     */
    @SuppressWarnings("unchecked")
    public static Object unwrapValue(Object value) {
        // ① PGobject（org.postgresql.util.PGobject）——按类名识别，反射取值（runtime-core 不硬依赖 pgjdbc）
        if (value != null && value.getClass().getName().endsWith("PGobject")) {
            try {
                Object text = value.getClass().getMethod("getValue").invoke(value);
                if (text instanceof String s && (s.startsWith("{") || s.startsWith("["))) {
                    return MAPPER.readValue(s, Object.class);
                }
            } catch (Exception e) {
                log.warn("PGobject jsonb 解包失败（保留原值以便复现）: {}", e.getMessage());
            }
            return value;
        }
        // ② 已序列化包裹
        if (!(value instanceof Map<?, ?> map) || map.size() != 2) {
            return value;
        }
        if (!"jsonb".equals(String.valueOf(map.get("type")))) {
            return value;
        }
        Object raw = map.get("value");
        if (!(raw instanceof String text) || text.isBlank()) {
            return value;
        }
        try {
            return MAPPER.readValue(text, Object.class);
        } catch (Exception e) {
            log.warn("jsonb 包裹解包失败（保留原值以便复现）: {}", e.getMessage());
            return value;
        }
    }
}
