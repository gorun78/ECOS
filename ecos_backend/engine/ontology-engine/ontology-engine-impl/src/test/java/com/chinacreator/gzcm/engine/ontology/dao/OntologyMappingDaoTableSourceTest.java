package com.chinacreator.gzcm.engine.ontology.dao;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 映射契约按本体过滤的表源门禁（E13，2026-11-27 演练实测修复）。
 *
 * <p><b>病灶</b>：{@code OntologyMappingDao.listMappingsByOntology} 曾把实体子查询硬编码到
 * {@code ecos_ontology.ecos_ontology_entity}（该 schema 同名表为空），而本体引擎实际把实体写入
 * 连接 {@code search_path} 首项 {@code ecos_control}。后果：实体永远匹配不上映射契约
 * ⇒ kb 实例抽取 {@code entityCount=0}、图谱永无节点（实测 issue
 * {@code MAPPING_INVALID 映射契约响应非法 ontologyId=ont001}）。</p>
 *
 * <p><b>本门钉两件事</b>：①实体子查询使用裸表名 {@code ecos_ontology_entity}（与
 * {@code OntologyEngineHealthDao} / {@code OntologyKgSyncDao} / {@code AutoDiscoverDao} 同口径，
 * 由 search_path 解析）；②不得再出现 {@code ecos_ontology.ecos_ontology_entity} 限定名。</p>
 */
class OntologyMappingDaoTableSourceTest {

    private static final class RecordingJdbc extends JdbcTemplate {
        final List<String> statements = new ArrayList<>();

        @Override
        public <T> List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> rowMapper) {
            statements.add(sql);
            return List.of();
        }

        @Override
        public <T> List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> rowMapper, Object... args) {
            statements.add(sql);
            return List.of();
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            statements.add(sql);
            return null;
        }

        @Override
        public int update(String sql, Object... args) {
            statements.add(sql);
            return 1;
        }

        @Override
        public List<java.util.Map<String, Object>> queryForList(String sql, Object... args) {
            statements.add(sql);
            return List.of();
        }

        @Override
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            statements.add(sql);
            return List.of();
        }
    }

    @Test
    @DisplayName("E13: 按 ontologyId 过滤映射的实体子查询走裸表名，不带 ecos_ontology. 前缀")
    void listMappingsByOntology_usesSearchPathResolvedEntityTable() throws Exception {
        RecordingJdbc jdbc = new RecordingJdbc();
        OntologyMappingDao dao = new OntologyMappingDao();
        java.lang.reflect.Field f = com.chinacreator.gzcm.runtime.core.database.support
                .JdbcTemplateDaoSupport.class.getDeclaredField("jdbcTemplate");
        f.setAccessible(true);
        f.set(dao, jdbc);

        dao.listMappingsByOntology("ont001");

        assertFalse(jdbc.statements.isEmpty(), "必须实际发出查询语句");
        String sql = jdbc.statements.get(jdbc.statements.size() - 1);
        assertFalse(sql.contains("ecos_ontology.ecos_ontology_entity"),
                "禁止硬编码 ecos_ontology.<实体表>（同名空表会导致过滤恒空、抽取恒 0）: " + sql);
        assertTrue(sql.contains("FROM ecos_ontology_entity e"),
                "实体子查询必须使用裸表名 ecos_ontology_entity（search_path 解析）: " + sql);
        assertTrue(sql.contains("e.ontology_id = ?"), "必须按 ontology_id 过滤: " + sql);
        assertTrue(sql.contains("e.is_deleted = 0"), "必须排除逻辑删除行: " + sql);
    }
}
