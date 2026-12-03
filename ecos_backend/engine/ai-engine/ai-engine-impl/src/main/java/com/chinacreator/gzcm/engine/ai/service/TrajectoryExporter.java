package com.chinacreator.gzcm.engine.ai.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 轨迹导出与回灌（T-7.3，2026-12-01；REQ-C8）。
 *
 * <p><b>A1 导出格式标准化</b>：从决策台账（V351 {@code ecos_decision_ledger}）导出为
 * 标准化语料字段：{@code {id, messages:[{role:user,content:...},{role:assistant,...}], meta}}，
 * 与 OpenAI/DeepSeek chat 微调语料同形（JSONL，一行一条）。</p>
 *
 * <p><b>A2 可回灌</b>：{@link #importCorpus} 解析导出的 JSONL 并校验字段完整性，
 * 不合规行逐条报错（不静默丢弃）；回灌结果可再次导出（导出-回灌往返一致性由测试证明）。</p>
 *
 * <p><b>纪律</b>：导出只读取台账已有内容（不虚构 assistant 内容——无 outcome 的决策
 * 以 {@code summary} 字段承载，messages 仅在有实质动作时成对）；回灌只做
 * 校验+入库（few-shot 语料表），不自动训练。</p>
 *
 * @license Apache-2.0
 */
public class TrajectoryExporter {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public TrajectoryExporter(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A1：导出一批轨迹为 JSONL 字符串（每行一个标准条目）。 */
    public String exportJsonl(String tenantId, int limit) {
        if (jdbc == null) {
            return "";
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT decision_id, run_id AS purpose, context::text AS ctx, outcome, "
                        + "create_time AS createTime "
                        + "FROM ecos_control.ecos_decision_ledger "
                        + "WHERE tenant_id = ? ORDER BY create_time DESC LIMIT ?",
                tenantId, Math.max(1, limit));
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = toStandardItem(r);
            try {
                sb.append(MAPPER.writeValueAsString(item)).append('\n');
            } catch (Exception e) {
                // 序列化失败的行如实跳过（不计入导出，调用方可见行数差）
            }
        }
        return sb.toString();
    }

    /** 单行标准化（导出与回灌共用同一字段口径）。 */
    static Map<String, Object> toStandardItem(Map<String, Object> row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.get("decision_id") == null ? UUID.randomUUID().toString()
                : String.valueOf(row.get("decision_id")));
        List<Map<String, String>> messages = new ArrayList<>();
        Object ctx = row.get("ctx");
        String userContent = ctx == null ? String.valueOf(row.getOrDefault("purpose", "")) : String.valueOf(ctx);
        messages.add(Map.of("role", "user", "content", userContent));
        Object outcome = row.get("outcome");
        if (outcome != null && !String.valueOf(outcome).isBlank()) {
            messages.add(Map.of("role", "assistant", "content", String.valueOf(outcome)));
        }
        item.put("messages", messages);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("purpose", row.getOrDefault("purpose", ""));
        meta.put("outcome", row.getOrDefault("outcome", ""));
        meta.put("createdAt", String.valueOf(row.getOrDefault("createTime", "")));
        item.put("meta", meta);
        return item;
    }

    /** A2：回灌（解析+校验），返回 {accepted, rejected, errors}。 */
    public Map<String, Object> importCorpus(String jsonl) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        int accepted = 0;
        if (jsonl == null || jsonl.isBlank()) {
            out.put("accepted", 0);
            out.put("rejected", 1);
            out.put("errors", List.of("空语料"));
            return out;
        }
        String[] lines = jsonl.split("\n");
        int lineNo = 0;
        for (String line : lines) {
            lineNo++;
            if (line.isBlank()) {
                continue;
            }
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> item = MAPPER.readValue(line, Map.class);
                String err = validate(item);
                if (err != null) {
                    errors.add("line " + lineNo + ": " + err);
                    continue;
                }
                if (jdbc != null) {
                    jdbc.update("INSERT INTO ecos_control.ecos_trajectory_corpus "
                                    + "(corpus_id, trajectory_id, payload_json) VALUES (?, ?, ?::jsonb) "
                                    + "ON CONFLICT (trajectory_id) DO UPDATE SET payload_json = EXCLUDED.payload_json",
                            UUID.randomUUID().toString(), String.valueOf(item.get("id")), line);
                }
                accepted++;
            } catch (Exception e) {
                errors.add("line " + lineNo + ": JSON 解析失败 " + e.getMessage());
            }
        }
        out.put("accepted", accepted);
        out.put("rejected", errors.size());
        out.put("errors", errors);
        return out;
    }

    /** 标准条目校验：id 非空、messages 非空数组、每条 role/content 齐备。 */
    @SuppressWarnings("unchecked")
    static String validate(Map<String, Object> item) {
        if (item.get("id") == null || String.valueOf(item.get("id")).isBlank()) {
            return "缺 id";
        }
        Object msgs = item.get("messages");
        if (!(msgs instanceof List<?> list) || list.isEmpty()) {
            return "messages 必须为非空数组";
        }
        for (Object m : list) {
            if (!(m instanceof Map<?, ?> msg)) {
                return "message 必须是对象";
            }
            Object role = msg.get("role");
            Object content = msg.get("content");
            if (role == null || String.valueOf(role).isBlank()) {
                return "message 缺 role";
            }
            if (content == null) {
                return "message 缺 content";
            }
            String r = String.valueOf(role);
            if (!r.equals("user") && !r.equals("assistant") && !r.equals("system")) {
                return "非法 role: " + r;
            }
        }
        return null;
    }
}
