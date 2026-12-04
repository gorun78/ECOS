package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * 轨迹语料 DAO（台账导出读 + 语料表写；F06-17/IR06 下沉）。
 *
 * <p>SQL 原在 TrajectoryExporter 内直持 JdbcTemplate，2026-12-04 P0-06 整改下沉至本 DAO。</p>
 */
@Repository
public class TrajectoryCorpusDao extends JdbcTemplateDaoSupport {

    /** 测试/非 Spring 场景工厂。 */
    public static TrajectoryCorpusDao of(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        TrajectoryCorpusDao dao = new TrajectoryCorpusDao();
        dao.jdbcTemplate = jdbc;
        return dao;
    }

    /** 导出源：按租户取台账行（新→旧，limit 截断）。 */
    public List<Map<String, Object>> listExportRows(String tenantId, int limit) {
        return jdbcTemplate.queryForList(
                "SELECT decision_id, run_id AS purpose, "
                        + "COALESCE(context_json, context)::text AS ctx, outcome, "
                        + "create_time AS createTime "
                        + "FROM ecos_control.ecos_decision_ledger "
                        + "WHERE tenant_id = ? ORDER BY create_time DESC LIMIT ?",
                tenantId, Math.max(1, limit));
    }

    /** 语料回灌 upsert（trajectory_id 冲突则替换 payload）。 */
    public int upsertCorpus(String corpusId, String trajectoryId, String payloadJson) {
        return update("INSERT INTO ecos_control.ecos_trajectory_corpus "
                        + "(corpus_id, trajectory_id, payload_json) VALUES (?, ?, ?::jsonb) "
                        + "ON CONFLICT (trajectory_id) DO UPDATE SET payload_json = EXCLUDED.payload_json",
                corpusId, trajectoryId, payloadJson);
    }
}
