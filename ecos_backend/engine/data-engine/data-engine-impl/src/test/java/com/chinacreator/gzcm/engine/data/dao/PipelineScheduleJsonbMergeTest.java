package com.chinacreator.gzcm.engine.data.dao;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PMO-75 批1-T1：调度更新必须是 JSONB <b>键级合并</b>，不得整列替换。
 *
 * <p>缺陷原态（修复前）：{@code SET definition = ?::jsonb} 会把定义根上
 * extensions 平铺键一并抹掉，进而令 {@code cancelExistingSchedule} 读不到旧
 * {@code scheduleId}（幽灵调度）。本测试锁定三件事：
 * ① SQL 走 {@code jsonb_set(..., '{schedule}', ...)} 且不含整列替换；
 * ② 参数是完整 schedule 对象（cron + scheduleId），不是只含 cron 的片段；
 * ③ DAO 写失败向上抛（Repository 层不吞）。
 */
class PipelineScheduleJsonbMergeTest {

    private static void injectJdbc(PipelineDefinitionDao dao, JdbcTemplate jdbc) {
        try {
            java.lang.reflect.Field f = com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport.class
                    .getDeclaredField("jdbcTemplate");
            f.setAccessible(true);
            f.set(dao, jdbc);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("updateDefinitionScheduleJson — SQL 必须用 jsonb_set 合并，禁 SET definition = ?::jsonb 整列替换")
    void usesJsonbSetNotWholeColumnReplace() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PipelineDefinitionDao dao = new PipelineDefinitionDao();
        injectJdbc(dao, jdbc);

        dao.updateDefinitionScheduleJson("{\"cron\":\"0 0 * * *\",\"scheduleId\":\"sid-1\"}", "p-1");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), any(Object[].class));
        String s = sql.getValue();
        assertTrue(s.contains("jsonb_set"), "必须走 jsonb_set 键级合并，实际 SQL=" + s);
        assertTrue(s.contains("'{schedule}'"), "合并目标键必须是 {schedule}，实际 SQL=" + s);
        assertFalse(s.contains("SET definition = ?::jsonb"),
                "禁止整列替换（会丢 extensions 等根键），实际 SQL=" + s);
    }

    @Test
    @DisplayName("updateDefinitionScheduleJson — 参数必须是完整 schedule 对象而非只含 cron 的片段")
    void passesWholeScheduleObject() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PipelineDefinitionDao dao = new PipelineDefinitionDao();
        injectJdbc(dao, jdbc);

        dao.updateDefinitionScheduleJson("{\"cron\":\"0 0 * * *\",\"scheduleId\":\"sid-1\"}", "p-1");

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), args.capture());
        Object[] a = args.getValue();
        assertEquals(2, a.length, "参数应为 (scheduleJson, id) 两项");
        assertEquals("p-1", a[1]);
        String json = String.valueOf(a[0]);
        assertTrue(json.contains("scheduleId"), "schedule 对象必须含 scheduleId，实际=" + json);
        assertTrue(json.contains("cron"), "schedule 对象必须含 cron，实际=" + json);
    }

    @Test
    @DisplayName("PipelineRepository.updateDefinitionSchedule — DAO 写失败必须向上抛，不得静默吞掉（C-01）")
    void repositoryPropagatesFailure() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("pg down"));
        PipelineDefinitionDao dao = new PipelineDefinitionDao();
        injectJdbc(dao, jdbc);
        com.chinacreator.gzcm.engine.data.pipeline.PipelineRepository repo =
                new com.chinacreator.gzcm.engine.data.pipeline.PipelineRepository(dao);

        assertThrows(RuntimeException.class,
                () -> repo.updateDefinitionSchedule("p-1", "0 0 * * *", "sid-1"),
                "调度写库失败必须抛出（原实现 log.warn 后返回 void，属于「写失败=保存成功」假绿）");
    }

    @Test
    @DisplayName("updateDefinitionScheduleJson — cron=null 时以 JSON null 清除 schedule 键内容")
    void clearsScheduleWithJsonNull() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PipelineDefinitionDao dao = new PipelineDefinitionDao();
        injectJdbc(dao, jdbc);
        com.chinacreator.gzcm.engine.data.pipeline.PipelineRepository repo =
                new com.chinacreator.gzcm.engine.data.pipeline.PipelineRepository(dao);

        repo.updateDefinitionSchedule("p-1", null, null);

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), args.capture());
        assertEquals("null", String.valueOf(args.getValue()[0]),
                "cron=null 应以 JSON null 清除 schedule（保留其他根键）");
    }
}
