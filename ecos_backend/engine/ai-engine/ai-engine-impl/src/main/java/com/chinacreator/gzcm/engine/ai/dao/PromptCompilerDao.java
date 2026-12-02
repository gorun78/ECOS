package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Map;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.stereotype.Repository;

/**
 * 数据访问收口（R2-B4-ai / 架构铁律 §2.5 #1 / IR06）：Prompt 编译器的 JDBC 落点。
 * <p>SQL 原样搬运自原 {@code service.PromptCompilerServiceImpl}，只搬不改语义；
 * 上下文拼装逻辑保留在 Service 层。</p>
 */
@Repository
public class PromptCompilerDao extends JdbcTemplateDaoSupport {

    public List<Map<String, Object>> searchTableNames(String pattern, int topK) {
        return jdbcTemplate.queryForList(
            "SELECT table_name, table_comment FROM information_schema.tables " +
            "WHERE table_schema = 'public' AND table_name LIKE ? LIMIT ?",
            pattern, topK);
    }

    /**
     * 可索引表真实计数（T-1.3 祛伪：取代原 documentCount=0 硬编码）。
     * <p>语义 = 当前 public schema 下可被编译器检索的表数（与 searchTableNames 同域）。</p>
     */
    public int countIndexableTables() {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public'",
            Integer.class);
        return count == null ? 0 : count;
    }
}
