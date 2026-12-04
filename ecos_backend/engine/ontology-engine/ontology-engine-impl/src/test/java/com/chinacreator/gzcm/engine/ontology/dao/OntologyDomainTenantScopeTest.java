package com.chinacreator.gzcm.engine.ontology.dao;

import com.chinacreator.gzcm.common.context.TenantContextHolder;
import com.chinacreator.gzcm.common.security.header.ServiceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * OW-002 验收测试 — 租户上下文缺失时的访问边界（fail-closed）。
 *
 * <p>修复前实测缺陷：{@code tid == null} 分支直接执行无 tenant 条件的全表
 * 查询/更新/删除（fail-open，普通请求可越权触达全部租户数据）。</p>
 *
 * <p>本测试在 SQL 边界上做真实断言：捕获 DAO 实际下发的 SQL 与参数，
 * 验证三种上下文组合下的谓词选择（无租户普通请求 / 有租户 / 无租户系统管理员）。</p>
 */
class OntologyDomainTenantScopeTest {

    /** 直接替换 protected jdbcTemplate 的测试子类（同包 + 子类可见）。 */
    static class ProbeDao extends OntologyDomainDao {
        void wire(JdbcTemplate t) {
            this.jdbcTemplate = t;
        }
    }

    private JdbcTemplate jdbc;
    private ProbeDao dao;

    @BeforeEach
    void setUp() {
        TenantContextHolder.clear();
        ServiceContext.clear();
        jdbc = mock(JdbcTemplate.class);
        dao = new ProbeDao();
        dao.wire(jdbc);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        ServiceContext.clear();
    }

    private final java.util.List<String> issuedSql = new java.util.ArrayList<>();

    private void installCaptor() {
        // 两个重载都要枚举到：无参谓词走 query(sql, rowMapper)，有参走 query(sql, rowMapper, args)
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
                .thenAnswer(inv -> {
                    issuedSql.add(inv.getArgument(0));
                    return List.of();
                });
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .thenAnswer(inv -> {
                    issuedSql.add(inv.getArgument(0));
                    return List.of();
                });
    }

    private String capturedSql(Runnable call) {
        issuedSql.clear();
        installCaptor();
        call.run();
        assertFalse(issuedSql.isEmpty(), "DAO 必须真实下发查询，未捕获到任何 SQL");
        return issuedSql.stream().filter(s -> s.contains("SELECT")).findFirst().orElse(issuedSql.get(0));
    }

    @Test
    @DisplayName("普通请求无租户上下文：查询必须只可见共享行（tenant_id IS NULL）")
    void findAllWithoutTenantFailsClosed() {
        // 无 ServiceContext → 非管理员
        String sql = capturedSql(() -> dao.findAll());
        assertTrue(sql.contains("tenant_id IS NULL"), "无租户普通请求必须带共享行谓词: " + sql);
        assertFalse(sql.contains("tenant_id = ?"), "无租户普通请求不得出现租户参数谓词: " + sql);
    }

    @Test
    @DisplayName("普通租户：查询为本租户 + 共享行")
    void findAllWithTenantScoped() {
        TenantContextHolder.setTenantId("t1");
        String sql = capturedSql(() -> dao.findAll());
        assertTrue(sql.contains("tenant_id = ?"), "有租户必须参数化租户谓词: " + sql);
        assertTrue(sql.contains("tenant_id IS NULL"), "共享行仍可见: " + sql);
    }

    @Test
    @DisplayName("系统管理员显式授权腿：无租户上下文可全局（显式授权）")
    void findAllAdminExplicitGlobal() {
        ServiceContext.set(ServiceContext.of("tr", "admin", "admin", null, null, null));
        String sql = capturedSql(() -> dao.findAll());
        assertFalse(sql.contains("tenant_id"), "管理员显式授权腿应为全局访问: " + sql);
    }

    @Test
    @DisplayName("非管理员角色（如 user）不得走全局腿")
    void nonAdminRoleNotGlobal() {
        ServiceContext.set(ServiceContext.of("tr", "u1", "user,editor", null, null, null));
        String sql = capturedSql(() -> dao.findAll());
        assertTrue(sql.contains("tenant_id IS NULL"), "非管理员必须 fail-closed: " + sql);
    }

    @Test
    @DisplayName("无租户普通请求：更新/删除必须限定共享行，禁止全局写")
    void updateDeleteWithoutTenantFailsClosed() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        dao.update("id1", "c", "n", null, null, null);
        ArgumentCaptor<String> upSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(upSql.capture(), any(Object[].class));
        assertTrue(upSql.getValue().contains("tenant_id IS NULL"),
                "无租户普通请求更新必须限定共享行: " + upSql.getValue());

        dao.delete("id1");
        ArgumentCaptor<String> delSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(delSql.capture(), any(Object[].class));
        assertTrue(delSql.getValue().contains("tenant_id IS NULL"),
                "无租户普通请求删除必须限定共享行: " + delSql.getValue());
    }

    @Test
    @DisplayName("isSystemAdmin 判定：仅 admin/ROLE_SUPER_ADMIN/SUPER_ADMIN 通过")
    void adminRoleDetection() {
        assertFalse(OntologyDomainDao.isSystemAdmin(), "无上下文 = 非管理员");
        ServiceContext.set(ServiceContext.of("tr", "u", "user", null, null, null));
        assertFalse(OntologyDomainDao.isSystemAdmin());
        ServiceContext.set(ServiceContext.of("tr", "u", "ROLE_USER, ROLE_SUPER_ADMIN", null, null, null));
        assertTrue(OntologyDomainDao.isSystemAdmin());
        ServiceContext.set(ServiceContext.of("tr", "u", "super_admin", null, null, null));
        assertTrue(OntologyDomainDao.isSystemAdmin());
    }
}
