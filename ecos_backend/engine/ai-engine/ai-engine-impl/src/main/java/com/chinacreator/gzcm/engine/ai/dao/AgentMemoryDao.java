package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * Agent 记忆 DAO（{@code ecos_ai.ecos_agent_memory}；F06-17/IR06 下沉）。
 *
 * <p>SQL 原在 AgentMemoryService 内直持 JdbcTemplate，2026-12-04 P0-06 整改下沉至本 DAO。</p>
 */
@Repository
public class AgentMemoryDao extends JdbcTemplateDaoSupport {

    /** 测试/非 Spring 场景工厂（Service 构造改收 DAO 后，PgTest 用本方法桥接裸 JdbcTemplate）。 */
    public static AgentMemoryDao of(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        AgentMemoryDao dao = new AgentMemoryDao();
        dao.jdbcTemplate = jdbc;
        return dao;
    }

    /** 已有行更新（命中计数 +1）；返回影响行数。 */
    public int touch(String tenantId, String agentId, String userId, String memoryKey,
                     String content, String sourceRunId) {
        return update("UPDATE ecos_ai.ecos_agent_memory SET content = ?, hit_count = hit_count + 1, "
                        + "source_run_id = ?, update_time = NOW() "
                        + "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ? "
                        + "AND is_deleted = 0",
                content, sourceRunId, tenantId, agentId, userId, memoryKey);
    }

    /** 首写插入；唯一键冲突由调用方按更新重试。 */
    public int insert(String id, String tenantId, String agentId, String userId,
                      String memoryKey, String content, int budgetChars, String sourceRunId) {
        return update("INSERT INTO ecos_ai.ecos_agent_memory "
                        + "(id, tenant_id, agent_id, user_id, memory_key, content, budget_chars, source_run_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, tenantId, agentId, userId, memoryKey, content, budgetChars, sourceRunId);
    }

    /** 召回行（命中降序）。 */
    public List<Map<String, Object>> listByHitDesc(String tenantId, String agentId, String userId) {
        return jdbcTemplate.queryForList(
                "SELECT memory_key, content FROM ecos_ai.ecos_agent_memory "
                        + "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND is_deleted = 0 "
                        + "ORDER BY hit_count DESC, update_time DESC",
                tenantId, agentId, userId);
    }

    /** 预算整合候选（命中升序 → 旧者优先淘汰）。 */
    public List<Map<String, Object>> listByHitAsc(String tenantId, String agentId, String userId) {
        return jdbcTemplate.queryForList(
                "SELECT memory_key, content FROM ecos_ai.ecos_agent_memory "
                        + "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND is_deleted = 0 "
                        + "ORDER BY hit_count ASC, update_time ASC",
                tenantId, agentId, userId);
    }

    /** 物理删除单条（预算淘汰 / 显式 clear 共用）。 */
    public int deleteOne(String tenantId, String agentId, String userId, String memoryKey) {
        return update("DELETE FROM ecos_ai.ecos_agent_memory "
                        + "WHERE tenant_id = ? AND agent_id = ? AND user_id = ? AND memory_key = ?",
                tenantId, agentId, userId, memoryKey);
    }
}
