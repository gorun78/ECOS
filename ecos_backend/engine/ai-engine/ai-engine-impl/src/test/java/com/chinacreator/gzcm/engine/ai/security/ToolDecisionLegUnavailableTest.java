package com.chinacreator.gzcm.engine.ai.security;

import com.chinacreator.gzcm.engine.ai.guardrail.ToolAdjudicationRequest;
import com.chinacreator.gzcm.engine.ai.guardrail.ToolDecision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * S1-3（2026-12-03）——裁决腿不可用三态：超时 / 503 信封 / 缺 opa 段，
 * 必须全部落 {@link ToolDecision.Verdict#FAIL_CLOSED}（503 语义），
 * 而<b>不是</b> DENY（403 语义），且与明确 DENY 严格分态（审查 §S1 的 fail-closed 面）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ToolDecisionLegUnavailableTest {

    @Mock
    private AgentToolSqlWhitelist sqlWhitelist;
    @Mock
    private AiSecurityEngineClient securityClient;
    @Mock
    private GuardrailAuditPublisher auditPublisher;
    @Mock
    private ObjectProvider<com.chinacreator.gzcm.engine.ai.dao.ToolPermissionBindingDao> bindingDaoProvider;

    private AgentToolPolicyGate gate;

    @BeforeEach
    void setUp() throws Exception {
        gate = new AgentToolPolicyGate(sqlWhitelist, securityClient, auditPublisher, bindingDaoProvider);
        // 审计腿必须可发：否则 FAIL_CLOSED 会被审计异常覆盖成 GUARDRAIL_AUDIT 面
        org.mockito.Mockito.doNothing().when(auditPublisher).auditOrThrow(any(), any());
    }

    private ToolAdjudicationRequest request() {
        return new ToolAdjudicationRequest(
                new ToolAdjudicationRequest.Subject("u-1001", List.of("dept_user"), "d01", "t-demo"),
                new ToolAdjudicationRequest.Action("TOOL_CALL", "scenario_list", "read"),
                new ToolAdjudicationRequest.Resource("sc-1", null, null, null, List.of("p1"), null),
                new ToolAdjudicationRequest.Environment("trace-1", "AGENT", "2026-12-03T00:00:00Z"));
    }

    @Test
    @DisplayName("S1-3a sysman 超时（异常上抛）⇒ FAIL_CLOSED，不折叠为 DENY")
    void timeoutMeansFailClosedNotDeny() throws Exception {
        when(securityClient.decideData(any())).thenThrow(new java.net.SocketTimeoutException("read timed out"));

        ToolDecision d = gate.review(request());

        assertEquals(ToolDecision.Verdict.FAIL_CLOSED, d.verdict(),
                "超时必须是 FAIL_CLOSED（503 语义）；折叠成 DENY 会让前端误报 403 无权限");
    }

    @Test
    @DisplayName("S1-3b sysman 503 信封（异常上抛）⇒ FAIL_CLOSED")
    void http503MeansFailClosed() throws Exception {
        when(securityClient.decideData(any()))
                .thenThrow(new org.springframework.web.client.HttpServerErrorException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));

        ToolDecision d = gate.review(request());

        assertEquals(ToolDecision.Verdict.FAIL_CLOSED, d.verdict());
    }

    @Test
    @DisplayName("S1-3c 响应缺 decision/allow 段（安全侧兜底态）⇒ FAIL_CLOSED")
    void missingDecisionFieldMeansFailClosed() throws Exception {
        // security 侧 OPA 不可用时回 {"source":"fallback"} 无 decision 字段
        when(securityClient.decideData(any())).thenReturn(Map.of("source", "fallback"));

        ToolDecision d = gate.review(request());

        assertEquals(ToolDecision.Verdict.FAIL_CLOSED, d.verdict(),
                "缺裁决字段必须 FAIL_CLOSED；把不可解析当 DENY 会掩盖 security 侧故障");
    }

    @Test
    @DisplayName("S1-3d 明确 DENY 保持 DENY（与 FAIL_CLOSED 分态，不误升 503）")
    void explicitDenyStaysDeny() throws Exception {
        when(securityClient.decideData(any())).thenReturn(Map.of("decision", "DENY", "policyId", "p-1"));

        ToolDecision d = gate.review(request());

        assertEquals(ToolDecision.Verdict.DENY, d.verdict(),
                "策略明确 DENY 不得被折叠成 FAIL_CLOSED（前端要区分 403 与 503）");
    }

    @Test
    @DisplayName("S1-3e 明确 ALLOW 保持 ALLOW")
    void explicitAllowStaysAllow() throws Exception {
        when(securityClient.decideData(any())).thenReturn(Map.of("decision", "ALLOW", "policyId", "p-2"));

        ToolDecision d = gate.review(request());

        assertEquals(ToolDecision.Verdict.ALLOW, d.verdict());
    }
}
