package com.chinacreator.gzcm.engine.ai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Agent 长期记忆持久化（T-4.3，2026-12-01；REQ-A7）。
 *
 * <p>口径（V377 表）：</p>
 * <ul>
 *   <li><b>A1 持久化 + 跨会话召回</b>：<code>remember</code> 幂等 upsert（key 冲突则
 *       update content+hit_count），<code>recall</code> 按租户/agent/user 返回到上限；</li>
 *   <li><b>A2 预算整合</b>：总量超 <code>budgetChars</code> 时按「最久未命中 → 命中最少」
 *       淘汰至预算内（确定性排序，可测）；</li>
 *   <li><b>A3 按 key 清除</b>：物理删除单 key，不影响其他记忆；运行历史可复现性
 *       不依赖本表（历史快照在 run 侧）；</li>
 *   <li><b>A4 只存结论</b>：content 截断至 500 字符；禁回写对话原文（调用方负责抽取，
 *       本类只存短事实）。</li>
 * </ul>
 *
 * <p>无 JdbcTemplate（单测/降级）：<code>pgl</code> 为 null 时全方法返回空/0，
 * 并 WARN 一次 —— 不伪装成功（与 QueryHistoryService 同纪律）。</p>
 *
 * @license Apache-2.0
 */
public class AgentMemoryService {

    private static final Logger log = LoggerFactory.getLogger(AgentMemoryService.class);

    /** 全局默认字符预算。 */
    static final int DEFAULT_BUDGET_CHARS = 2000;
    /** 单条结论上限（V377 content 列宽 500）。 */
    static final int MAX_CONTENT_CHARS = 500;

    private final JdbcTemplate jdbc;

    public AgentMemoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 写入/更新一条记忆（幂等：同 key 更新 content 与 hit_count+1）。
     *
     * @return true=已写入；false=存储不可用（已 WARN，不抛）
     */
    public boolean remember(String tenantId, String agentId, String userId,
                            String memoryKey, String content, String sourceRunId) {
        if (jdbc == null) {
            log.warn("[memory] JdbcTemplate 未装配，remember 被跳过（不伪装成功） key={}", memoryKey);
            return false;
        }
        if (memoryKey == null || memoryKey.isBlank() || content == null || content.isBlank()) {
            return false;
        }
        String safe = content.length() > MAX_CONTENT_CHARS
                ? content.substring(0, MAX_CONTENT_CHARS) : content;
        String t = orDefault(tenantId, "default");
        String a = orDefault(agentId, "default");
        String u = orDefault(userId, "anonymous");

        int updated = jdbc.update(
                "UPDATE ecos_ai.ecos_agent_memory SET content = ?, hit_count = hit_count + 1, " +
                "source_run_id = ?, update_time = NOW() " +
                "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ? AND is_deleted = 0",
                safe, sourceRunId, t, a, u, memoryKey);
        if (updated > 0) {
            return true;
        }
        try {
            jdbc.update(
                    "INSERT INTO ecos_ai.ecos_agent_memory " +
                    "(id, tenant_id, agent_id, user_id, memory_key, content, budget_chars, source_run_id) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), t, a, u, memoryKey, safe, DEFAULT_BUDGET_CHARS, sourceRunId);
            return true;
        } catch (RuntimeException e) {
            // 并发首写撞唯一键：按更新重试一次（幂等语义不变）
            int retried = jdbc.update(
                    "UPDATE ecos_ai.ecos_agent_memory SET content = ?, hit_count = hit_count + 1, " +
                    "source_run_id = ?, update_time = NOW() " +
                    "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ? AND is_deleted = 0",
                    safe, sourceRunId, t, a, u, memoryKey);
            log.debug("[memory] 首写冲突按更新重试 key={} retried={} err={}", memoryKey, retried, e.getMessage());
            return retried > 0;
        }
    }

    /**
     * 召回（A1 跨会话）：按命中次数降序返回记忆 key→content（预算内总量）。
     */
    public Map<String, String> recall(String tenantId, String agentId, String userId) {
        Map<String, String> out = new LinkedHashMap<>();
        if (jdbc == null) {
            log.warn("[memory] JdbcTemplate 未装配，recall 返回空（不伪装成功）");
            return out;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT memory_key, content FROM ecos_ai.ecos_agent_memory " +
                "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND is_deleted = 0 " +
                "ORDER BY hit_count DESC, update_time DESC",
                orDefault(tenantId, "default"), orDefault(agentId, "default"), orDefault(userId, "anonymous"));
        for (Map<String, Object> r : rows) {
            out.put(String.valueOf(r.get("memory_key")), String.valueOf(r.get("content")));
        }
        return out;
    }

    /**
     * 预算整合（A2）：总量超预算时按「命中少 → 更旧」淘汰，返回被淘汰的 key 列表。
     * 确定性排序（hit_count asc, update_time asc），便于测试与审计。
     */
    public List<String> enforceBudget(String tenantId, String agentId, String userId, int budgetChars) {
        List<String> evicted = new ArrayList<>();
        if (jdbc == null) {
            log.warn("[memory] JdbcTemplate 未装配，enforceBudget 跳过");
            return evicted;
        }
        int budget = budgetChars > 0 ? budgetChars : DEFAULT_BUDGET_CHARS;
        String t = orDefault(tenantId, "default");
        String a = orDefault(agentId, "default");
        String u = orDefault(userId, "anonymous");

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT memory_key, content FROM ecos_ai.ecos_agent_memory " +
                "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND is_deleted = 0 " +
                "ORDER BY hit_count ASC, update_time ASC",
                t, a, u);
        int total = 0;
        for (Map<String, Object> r : rows) {
            total += String.valueOf(r.get("content")).length();
        }
        for (Map<String, Object> r : rows) {
            if (total <= budget) {
                break;
            }
            String key = String.valueOf(r.get("memory_key"));
            int len = String.valueOf(r.get("content")).length();
            int del = jdbc.update(
                    "DELETE FROM ecos_ai.ecos_agent_memory " +
                    "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ?",
                    t, a, u, key);
            if (del > 0) {
                total -= len;
                evicted.add(key);
            }
        }
        if (!evicted.isEmpty()) {
            log.info("[memory] 预算整合淘汰 {} 条 key={} 剩余≈{} 字（预算 {}）",
                    evicted.size(), evicted, total, budget);
        }
        return evicted;
    }

    /**
     * 按 key 清除（A3）：物理删除单条，不影响同用户其他记忆与历史运行复现。
     *
     * @return 删除行数（0=key 不存在或存储不可用）
     */
    public int clear(String tenantId, String agentId, String userId, String memoryKey) {
        if (jdbc == null) {
            log.warn("[memory] JdbcTemplate 未装配，clear 跳过 key={}", memoryKey);
            return 0;
        }
        return jdbc.update(
                "DELETE FROM ecos_ai.ecos_agent_memory " +
                "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ?",
                orDefault(tenantId, "default"), orDefault(agentId, "default"),
                orDefault(userId, "anonymous"), memoryKey);
    }

    private static String orDefault(String v, String dft) {
        return v == null || v.isBlank() ? dft : v;
    }
}
