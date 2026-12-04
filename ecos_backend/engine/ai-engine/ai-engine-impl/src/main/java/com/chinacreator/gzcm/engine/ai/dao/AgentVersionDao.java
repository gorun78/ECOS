package com.chinacreator.gzcm.engine.ai.dao;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * Agent 版本化 DAO（V391；P0-05）。
 *
 * <p>纪律：版本行只 INSERT + status 列 UPDATE（config_json 不可变）；所有读写按 tenant 过滤。</p>
 */
@Repository
public class AgentVersionDao extends JdbcTemplateDaoSupport {

    private static final String TABLE = "ecos_ai.ecos_agent_version";
    private static final String COLUMNS = "id, tenant_id, agent_id, version_no, config_json, config_hash, "
            + "status, release_note, published_by, published_at, superseded_at, rollback_from, "
            + "create_time, update_time, create_by, update_by, is_deleted";

    /** 版本行（BeanPropertyRowMapper 兼容：snake_case → camelCase 自动映射）。 */
    public static class AgentVersionRow {
        private String id;
        private String tenantId;
        private String agentId;
        private Integer versionNo;
        private String configJson;
        private String configHash;
        private String status;
        private String releaseNote;
        private String publishedBy;
        private LocalDateTime publishedAt;
        private LocalDateTime supersededAt;
        private Integer rollbackFrom;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getTenantId() { return tenantId; }
        public void setTenantId(String tenantId) { this.tenantId = tenantId; }
        public String getAgentId() { return agentId; }
        public void setAgentId(String agentId) { this.agentId = agentId; }
        public Integer getVersionNo() { return versionNo; }
        public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
        public String getConfigJson() { return configJson; }
        public void setConfigJson(String configJson) { this.configJson = configJson; }
        public String getConfigHash() { return configHash; }
        public void setConfigHash(String configHash) { this.configHash = configHash; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public String getReleaseNote() { return releaseNote; }
        public void setReleaseNote(String releaseNote) { this.releaseNote = releaseNote; }
        public String getPublishedBy() { return publishedBy; }
        public void setPublishedBy(String publishedBy) { this.publishedBy = publishedBy; }
        public LocalDateTime getPublishedAt() { return publishedAt; }
        public void setPublishedAt(LocalDateTime publishedAt) { this.publishedAt = publishedAt; }
        public LocalDateTime getSupersededAt() { return supersededAt; }
        public void setSupersededAt(LocalDateTime supersededAt) { this.supersededAt = supersededAt; }
        public Integer getRollbackFrom() { return rollbackFrom; }
        public void setRollbackFrom(Integer rollbackFrom) { this.rollbackFrom = rollbackFrom; }
    }

    /** 该 agent 当前最大版本号（无则 0）。 */
    public int maxVersionNo(String tenantId, String agentId) {
        Integer n = queryInt("SELECT COALESCE(MAX(version_no), 0) FROM " + TABLE
                + " WHERE tenant_id = ? AND agent_id = ? AND is_deleted = 0", tenantId, agentId);
        return n == null ? 0 : n;
    }

    /** 当前 ACTIVE 版本。 */
    public Optional<AgentVersionRow> findActive(String tenantId, String agentId) {
        List<AgentVersionRow> rows = queryList("SELECT " + COLUMNS + " FROM " + TABLE
                        + " WHERE tenant_id = ? AND agent_id = ? AND status = 'ACTIVE' AND is_deleted = 0 "
                        + "ORDER BY version_no DESC LIMIT 1",
                AgentVersionRow.class, tenantId, agentId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 指定版本。 */
    public Optional<AgentVersionRow> findVersion(String tenantId, String agentId, int versionNo) {
        List<AgentVersionRow> rows = queryList("SELECT " + COLUMNS + " FROM " + TABLE
                        + " WHERE tenant_id = ? AND agent_id = ? AND version_no = ? AND is_deleted = 0",
                AgentVersionRow.class, tenantId, agentId, versionNo);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 版本列表（新→旧）。 */
    public List<AgentVersionRow> listVersions(String tenantId, String agentId) {
        return queryList("SELECT " + COLUMNS + " FROM " + TABLE
                        + " WHERE tenant_id = ? AND agent_id = ? AND is_deleted = 0 "
                        + "ORDER BY version_no DESC",
                AgentVersionRow.class, tenantId, agentId);
    }

    /** 发布新版本：插入 ACTIVE 快照并返回落库行。 */
    public AgentVersionRow publish(String tenantId, String agentId, String configJson,
                                   String releaseNote, String actorId) {
        int next = maxVersionNo(tenantId, agentId) + 1;
        String id = UUID.randomUUID().toString();
        String hash = sha256(configJson);
        insert("INSERT INTO " + TABLE + " (id, tenant_id, agent_id, version_no, config_json, config_hash, "
                        + "status, release_note, published_by, create_by, update_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?)",
                id, tenantId, agentId, next, configJson, hash, releaseNote, actorId, actorId, actorId);
        AgentVersionRow row = new AgentVersionRow();
        row.setId(id);
        row.setTenantId(tenantId);
        row.setAgentId(agentId);
        row.setVersionNo(next);
        row.setConfigJson(configJson);
        row.setConfigHash(hash);
        row.setStatus("ACTIVE");
        row.setReleaseNote(releaseNote);
        row.setPublishedBy(actorId);
        return row;
    }

    /** 把除 keepVersionNo 外的 ACTIVE 版本置 SUPERSEDED（发布/回滚共用）。 */
    public int supersedeOthers(String tenantId, String agentId, int keepVersionNo, String actorId) {
        return update("UPDATE " + TABLE + " SET status = 'SUPERSEDED', superseded_at = CURRENT_TIMESTAMP, "
                        + "update_by = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE tenant_id = ? AND agent_id = ? AND status = 'ACTIVE' AND version_no <> ? "
                        + "AND is_deleted = 0",
                actorId, tenantId, agentId, keepVersionNo);
    }

    /** 回滚：目标版本置 ACTIVE 并记 rollback_from。 */
    public int rollbackTo(String tenantId, String agentId, int targetVersionNo, int fromVersionNo, String actorId) {
        return update("UPDATE " + TABLE + " SET status = 'ACTIVE', rollback_from = ?, superseded_at = NULL, "
                        + "update_by = ?, update_time = CURRENT_TIMESTAMP "
                        + "WHERE tenant_id = ? AND agent_id = ? AND version_no = ? AND is_deleted = 0",
                fromVersionNo, actorId, tenantId, agentId, targetVersionNo);
    }

    private static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
