package com.chinacreator.gzcm.engine.ontology.dao;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.chinacreator.gzcm.common.context.TenantContextHolder;
import com.chinacreator.gzcm.engine.ontology.model.OntologyDomain;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * B3c 数据访问收口（R2/B3c）：领域 CRUD（{@code ecos_ontology.ecos_domain} 表）。
 *
 * <p><b>D132（2026-11-16 验证）表名必须 schema 限定</b>：裸名 {@code ecos_ontology_domain}
 * 在 {@code search_path} 里先命中 {@code public.ecos_ontology_domain}（V120 建的空壳，无业务数据），
 * 而真正的业务域表是<b>另一张表名</b> {@code ecos_ontology.ecos_domain}——它是
 * {@code ecos_ontology_entity} / {@code ecos_glossary_term} / {@code ecos_wm_goal} 三张表的
 * 外键父表。裸名读写的后果：域列表只看到空壳里的探针行，且把空壳域 id 写进实体
 * {@code domain_id} 必撞外键（PUT /ontology/objects/{id}/domain 恒 409）。同批把列名
 * 对齐真源：时间列是 {@code created_at} / {@code updated_at}（空壳才是 create_time/update_time）。</p>
 *
 * <p>PMO-30 P1-1 多租户 RLS 全部原样搬运：SELECT 加 {@code (tenant_id = ? OR tenant_id IS NULL)}
 * 共享可见；INSERT 从 {@link TenantContextHolder} 打标；UPDATE 不改 tenant_id；
 * DELETE 限本租户或共享行。</p>
 */
@Repository
public class OntologyDomainDao extends JdbcTemplateDaoSupport {

    /** 权威域表（schema 限定，见类注释 D132）。 */
    private static final String DOMAIN_TABLE = "ecos_ontology.ecos_domain";

    private final RowMapper<OntologyDomain> ROW_MAPPER = (rs, rn) -> {
        OntologyDomain d = new OntologyDomain();
        d.setId(rs.getString("id"));
        d.setCode(rs.getString("code"));
        d.setName(rs.getString("name"));
        d.setOwner(rs.getString("owner"));
        d.setDescription(rs.getString("description"));
        d.setStatus(rs.getString("status"));
        d.setSortOrder(rs.getInt("sort_order"));
        d.setCreatedAt(ts(rs.getTimestamp("created_at")));
        d.setUpdatedAt(ts(rs.getTimestamp("updated_at")));
        return d;
    };

    private static LocalDateTime ts(Timestamp t) {
        return t != null ? t.toLocalDateTime() : null;
    }

    private static String currentTenantId() {
        return TenantContextHolder.getTenantId();
    }

    /**
     * OW-002：系统管理员判定（显式授权腿）。
     * <p>角色来自 {@code ServiceContext}（X-ECOS-ROLE 信任头 / JWT roles claim）。
     * {@code admin / ROLE_SUPER_ADMIN / SUPER_ADMIN} 视为系统管理员；其余一律按普通租户请求处理。</p>
     */
    static boolean isSystemAdmin() {
        try {
            var ctx = com.chinacreator.gzcm.common.security.header.ServiceContext.current();
            if (ctx == null || ctx.getRoles() == null) {
                return false;
            }
            for (String r : ctx.getRoles().split(",")) {
                String role = r.trim();
                if ("admin".equalsIgnoreCase(role) || "ROLE_SUPER_ADMIN".equalsIgnoreCase(role)
                        || "SUPER_ADMIN".equalsIgnoreCase(role)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * OW-002：租户上下文缺失时 fail-closed。
     * <p>此前 {@code tid == null} 分支直接执行无 tenant 条件的全表查询/修改（fail-open，
     * 数据范围从当前租户扩大为全局）。现语义：</p>
     * <ul>
     *   <li>有 tenant → 本租户可见（含共享行 tenant_id IS NULL）；</li>
     *   <li>无 tenant + 系统管理员 → 全局访问（显式授权，写审计日志）；</li>
     *   <li>无 tenant + 普通请求 → <b>只允许共享行（tenant_id IS NULL）</b>，禁止触达任何租户数据。</li>
     * </ul>
     */
    private static boolean globalAccessAllowed() {
        if (currentTenantId() != null && !currentTenantId().isBlank()) {
            return false;
        }
        boolean admin = isSystemAdmin();
        if (admin) {
            org.slf4j.LoggerFactory.getLogger(OntologyDomainDao.class)
                .info("OW-002: 系统管理员在无租户上下文下执行全局访问（显式授权腿）");
        }
        return admin;
    }

    public List<OntologyDomain> findAll() {
        String base = "SELECT d.* FROM " + DOMAIN_TABLE + " d";
        String tid = currentTenantId();
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                return jdbcTemplate.query(base + " ORDER BY d.sort_order, d.created_at DESC", ROW_MAPPER);
            }
            // OW-002 fail-closed：无租户上下文仅可见共享行
            return jdbcTemplate.query(
                base + " WHERE d.tenant_id IS NULL ORDER BY d.sort_order, d.created_at DESC", ROW_MAPPER);
        }
        return jdbcTemplate.query(
            base + " WHERE (d.tenant_id = ? OR d.tenant_id IS NULL) ORDER BY d.sort_order, d.created_at DESC",
            ROW_MAPPER, tid);
    }

    public Optional<OntologyDomain> findByCode(String code) {
        String tid = currentTenantId();
        String sql;
        Object[] args;
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE code = ?";
                args = new Object[]{code};
            } else {
                sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE code = ? AND tenant_id IS NULL";
                args = new Object[]{code};
            }
        } else {
            sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE code = ? AND (tenant_id = ? OR tenant_id IS NULL)";
            args = new Object[]{code, tid};
        }
        List<OntologyDomain> list = jdbcTemplate.query(sql, ROW_MAPPER, args);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public Optional<OntologyDomain> findById(String id) {
        String tid = currentTenantId();
        String sql;
        Object[] args;
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE id = ?";
                args = new Object[]{id};
            } else {
                sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE id = ? AND tenant_id IS NULL";
                args = new Object[]{id};
            }
        } else {
            sql = "SELECT * FROM " + DOMAIN_TABLE + " WHERE id = ? AND (tenant_id = ? OR tenant_id IS NULL)";
            args = new Object[]{id, tid};
        }
        List<OntologyDomain> list = jdbcTemplate.query(sql, ROW_MAPPER, args);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public boolean existsByCode(String code) {
        String tid = currentTenantId();
        Long count;
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + DOMAIN_TABLE + " WHERE code = ?", Long.class, code);
            } else {
                count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + DOMAIN_TABLE + " WHERE code = ? AND tenant_id IS NULL", Long.class, code);
            }
        } else {
            count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + DOMAIN_TABLE + " WHERE code = ? AND (tenant_id = ? OR tenant_id IS NULL)",
                Long.class, code, tid);
        }
        return count != null && count > 0;
    }

    public int insert(OntologyDomain domain) {
        String tid = currentTenantId();
        return jdbcTemplate.update("""
            INSERT INTO ecos_ontology.ecos_domain (id, code, name, owner, description, status, sort_order, tenant_id, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
            """, domain.getId(), domain.getCode(), domain.getName(),
            domain.getOwner(), domain.getDescription(), domain.getStatus(), domain.getSortOrder(), tid);
    }

    public int update(String id, String code, String name, String owner, String description, String status) {
        String tid = currentTenantId();
        String sql;
        Object[] args;
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                sql = """
                    UPDATE ecos_ontology.ecos_domain SET
                        code = COALESCE(?, code),
                        name = COALESCE(?, name),
                        owner = COALESCE(?, owner),
                        description = COALESCE(?, description),
                        status = COALESCE(?, status),
                        updated_at = NOW()
                    WHERE id = ?
                    """;
                args = new Object[]{code, name, owner, description, status, id};
            } else {
                // OW-002 fail-closed：无租户上下文只允许改共享行
                sql = """
                    UPDATE ecos_ontology.ecos_domain SET
                        code = COALESCE(?, code),
                        name = COALESCE(?, name),
                        owner = COALESCE(?, owner),
                        description = COALESCE(?, description),
                        status = COALESCE(?, status),
                        updated_at = NOW()
                    WHERE id = ? AND tenant_id IS NULL
                    """;
                args = new Object[]{code, name, owner, description, status, id};
            }
        } else {
            sql = """
                UPDATE ecos_ontology.ecos_domain SET
                    code = COALESCE(?, code),
                    name = COALESCE(?, name),
                    owner = COALESCE(?, owner),
                    description = COALESCE(?, description),
                    status = COALESCE(?, status),
                    updated_at = NOW()
                WHERE id = ? AND (tenant_id = ? OR tenant_id IS NULL)
                """;
            args = new Object[]{code, name, owner, description, status, id, tid};
        }
        return jdbcTemplate.update(sql, args);
    }

    public int delete(String id) {
        String tid = currentTenantId();
        String sql;
        Object[] args;
        if (tid == null || tid.isBlank()) {
            if (globalAccessAllowed()) {
                sql = "DELETE FROM " + DOMAIN_TABLE + " WHERE id = ?";
            } else {
                // OW-002 fail-closed：无租户上下文只允许删共享行
                sql = "DELETE FROM " + DOMAIN_TABLE + " WHERE id = ? AND tenant_id IS NULL";
            }
            args = new Object[]{id};
        } else {
            sql = "DELETE FROM " + DOMAIN_TABLE + " WHERE id = ? AND (tenant_id = ? OR tenant_id IS NULL)";
            args = new Object[]{id, tid};
        }
        return jdbcTemplate.update(sql, args);
    }

    public int countEntitiesByDomain(String domainCode) {
        String tid = currentTenantId();
        String sql;
        Object[] args;
        if (tid == null || tid.isBlank()) {
            sql = "SELECT COUNT(*) FROM ecos_ontology_entity e " +
                  "INNER JOIN " + DOMAIN_TABLE + " d ON e.domain_id = d.id " +
                  "WHERE d.code = ?";
            args = new Object[]{domainCode};
        } else {
            sql = "SELECT COUNT(*) FROM ecos_ontology_entity e " +
                  "INNER JOIN " + DOMAIN_TABLE + " d ON e.domain_id = d.id " +
                  "WHERE d.code = ? AND (e.tenant_id = ? OR e.tenant_id IS NULL)";
            args = new Object[]{domainCode, tid};
        }
        Long count = jdbcTemplate.queryForObject(sql, Long.class, args);
        return count != null ? count.intValue() : 0;
    }

    public List<OntologyDomain> searchDomains(String keyword, int limit) {
        String tid = currentTenantId();
        StringBuilder sql = new StringBuilder("SELECT d.* FROM " + DOMAIN_TABLE + " d");
        List<Object> params = new ArrayList<>();

        boolean hasCond = false;
        if (tid != null && !tid.isBlank()) {
            sql.append(hasCond ? " AND " : " WHERE ");
            sql.append("(d.tenant_id = ? OR d.tenant_id IS NULL)");
            params.add(tid);
            hasCond = true;
        } else if (!globalAccessAllowed()) {
            // OW-002 fail-closed：无租户上下文仅搜索共享行
            sql.append(" WHERE d.tenant_id IS NULL");
            hasCond = true;
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(hasCond ? " AND " : " WHERE ");
            sql.append("(d.name ILIKE ? OR d.code ILIKE ? OR d.description ILIKE ?)");
            String like = "%" + keyword + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            hasCond = true;
        }
        sql.append(" ORDER BY d.sort_order, d.created_at DESC LIMIT ?");
        params.add(Math.max(1, Math.min(limit, 200)));

        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }
}
