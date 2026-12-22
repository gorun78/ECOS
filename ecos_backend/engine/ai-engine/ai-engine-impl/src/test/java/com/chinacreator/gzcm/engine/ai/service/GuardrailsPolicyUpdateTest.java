package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.common.exception.NotFoundException;
import com.chinacreator.gzcm.engine.ai.dao.GuardrailsPolicyDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 护栏策略 CRUD —— PUT 真实化与 parameters 落库（2026-12-21 智能体编辑抽屉批）。
 *
 * <p>存在理由：原 {@code PUT /api/v1/guardrails/policies/{id}} 只有占位 404，
 * {@code insertPolicy} 把 parameters 硬写成 {@code "[]"}，导致智能体侧"护栏信息编辑"
 * 无处落地。本测试钉住：</p>
 * <ul>
 *   <li>create 把请求体 parameters 真实序列化落库（不再是空数组）；</li>
 *   <li>update 按 id 合并：缺省字段沿用既有行，显式字段覆盖；</li>
 *   <li>id 不存在 → NotFoundException（404，不伪装成 400 校验错）；</li>
 *   <li>DA 更新返回 0 行 → NotFoundException（并发删除后的如实反馈）。</li>
 * </ul>
 */
class GuardrailsPolicyUpdateTest {

    private GuardrailsPolicyDao dao;
    private GuardrailsServiceImpl service;

    @BeforeEach
    void setUp() {
        dao = mock(GuardrailsPolicyDao.class);
        service = new GuardrailsServiceImpl(dao, null, null, null);
    }

    private static Map<String, Object> existingRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "gr-1");
        row.put("name", "PII 脱敏");
        row.put("type", "pii_redaction");
        row.put("severity", "block");
        row.put("is_enabled", true);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("piiTypes", List.of("phone"));
        row.put("parameters", params);
        return row;
    }

    @Test
    @DisplayName("create：parameters 真实落库（jsonb 序列化，非固定 '[]'）")
    void createPersistsParameters() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "PII 脱敏");
        body.put("type", "pii_redaction");
        body.put("severity", "block");
        body.put("parameters", Map.of("piiTypes", List.of("phone", "idCard")));

        service.createPolicy(body);

        ArgumentCaptor<String> paramsCaptor = ArgumentCaptor.forClass(String.class);
        verify(dao).insertPolicy(anyString(), eq("PII 脱敏"), eq("pii_redaction"), eq("block"),
                eq(true), paramsCaptor.capture());
        String json = paramsCaptor.getValue();
        assertTrue(json.contains("phone") && json.contains("idCard"),
                "parameters 必须真实序列化落库，实际: " + json);
    }

    @Test
    @DisplayName("update：显式字段覆盖、缺省字段沿用既有行")
    void updateMergesExistingRow() {
        when(dao.listPolicies()).thenReturn(List.of(existingRow()));
        when(dao.updatePolicy(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString()))
                .thenReturn(1);

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("severity", "warn");
        patch.put("parameters", Map.of("piiTypes", List.of("phone", "email"), "confidenceThreshold", 0.9));

        Map<String, Object> result = service.updatePolicy("gr-1", patch);

        ArgumentCaptor<String> paramsCaptor = ArgumentCaptor.forClass(String.class);
        verify(dao).updatePolicy(eq("gr-1"), eq("PII 脱敏"), eq("pii_redaction"), eq("warn"),
                eq(true), paramsCaptor.capture());
        String json = paramsCaptor.getValue();
        assertTrue(json.contains("email") && json.contains("0.9"), "参数须随更新落库: " + json);
        assertEquals("warn", result.get("severity"));
        assertEquals("PII 脱敏", result.get("name"), "未传 name 应沿用既有行");
    }

    @Test
    @DisplayName("update：id 不存在 → NotFoundException（404），不伪装 400")
    void updateMissingIdThrowsNotFound() {
        when(dao.listPolicies()).thenReturn(List.of(existingRow()));
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("severity", "warn");
        assertThrows(NotFoundException.class, () -> service.updatePolicy("gr-404", patch));
    }

    @Test
    @DisplayName("update：DB 返回 0 行（并发删除）→ NotFoundException")
    void updateZeroRowsThrowsNotFound() {
        when(dao.listPolicies()).thenReturn(List.of(existingRow()));
        when(dao.updatePolicy(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString()))
                .thenReturn(0);
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("severity", "warn");
        assertThrows(NotFoundException.class, () -> service.updatePolicy("gr-1", patch));
    }
}
