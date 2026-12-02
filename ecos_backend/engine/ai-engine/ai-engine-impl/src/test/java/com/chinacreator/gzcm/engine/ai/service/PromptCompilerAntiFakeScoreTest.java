package com.chinacreator.gzcm.engine.ai.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.chinacreator.gzcm.engine.ai.dao.PromptCompilerDao;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T-1.3 祛伪验收（2026-12-01）：PromptCompiler 不再输出固定 0.85 评分，
 * 评分必须由确定性表名匹配驱动；索引状态 documentCount 必须来自真实计数。
 */
@ExtendWith(MockitoExtension.class)
class PromptCompilerAntiFakeScoreTest {

    @Mock
    private PromptCompilerDao dao;

    @Test
    @DisplayName("T-1.3-A1: 评分由表名匹配驱动 — 完全同名 1.0 / 前缀 0.9 / 包含 0.8 / 其余 0.7")
    void deterministicScoreByMatchKind() {
        assertEquals(1.0, PromptCompilerServiceImpl.deterministicMatchScore("sys_config", "sys_config"));
        assertEquals(0.9, PromptCompilerServiceImpl.deterministicMatchScore("sys_conf", "sys_config_extra"));
        assertEquals(0.8, PromptCompilerServiceImpl.deterministicMatchScore("config", "sys_config"));
        assertEquals(0.7, PromptCompilerServiceImpl.deterministicMatchScore("zzz", "abc"));
    }

    @Test
    @DisplayName("T-1.3-A1': 空输入返回 null（显式无评分，禁常数冒充）")
    void deterministicScoreNullOnEmpty() {
        assertNull(PromptCompilerServiceImpl.deterministicMatchScore("", "sys_config"));
        assertNull(PromptCompilerServiceImpl.deterministicMatchScore(null, "sys_config"));
        assertNull(PromptCompilerServiceImpl.deterministicMatchScore("q", "  "));
    }

    @Test
    @DisplayName("T-1.3-A1'': compileContext 输出的 score 全部来自确定性评分，绝非常数 0.85")
    void compileContextUsesComputedScores() {
        when(dao.searchTableNames(anyString(), anyInt())).thenReturn(List.of(
                Map.of("table_name", "sys_config", "table_comment", "配置表"),
                Map.of("table_name", "sys_config_history", "table_comment", "配置历史")
        ));
        PromptCompilerServiceImpl service = new PromptCompilerServiceImpl(dao);
        Map<String, Object> result = service.compileContext(Map.of("query", "sys_conf", "topK", 5));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sources = (List<Map<String, Object>>) result.get("sources");
        assertEquals(2, sources.size());
        for (Map<String, Object> source : sources) {
            assertNotEquals(0.85, source.get("score"),
                    "score 不得为固定 0.85（T-1.3 红线）");
            assertTrue(source.get("score") instanceof Double);
        }
        assertEquals(0.9, sources.get(0).get("score"), "sys_conf 对 sys_config 属前缀匹配，应为 0.9");
    }

    @Test
    @DisplayName("T-1.3-A2: 检索异常时 sources 为空（显式空而非造假分）")
    void retrievalExceptionYieldsEmptySources() {
        when(dao.searchTableNames(anyString(), anyInt())).thenThrow(new RuntimeException("db down"));
        PromptCompilerServiceImpl service = new PromptCompilerServiceImpl(dao);
        Map<String, Object> result = service.compileContext(Map.of("query", "anything"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sources = (List<Map<String, Object>>) result.get("sources");
        assertTrue(sources.isEmpty());
    }

    @Test
    @DisplayName("T-1.3-A2': documentCount 来自真实计数而非固定 0")
    void indexStatusDocumentCountIsReal() {
        when(dao.countIndexableTables()).thenReturn(42);
        PromptCompilerServiceImpl service = new PromptCompilerServiceImpl(dao);
        Map<String, Object> status = service.getIndexStatus();
        assertEquals(42, status.get("documentCount"));
        verify(dao, times(1)).countIndexableTables();
    }
}
