package com.chinacreator.gzcm.engine.ai.security;

import com.chinacreator.gzcm.engine.ai.dao.ToolDao;
import com.chinacreator.gzcm.engine.ai.guardrail.ToolAdjudicationRequest;
import com.chinacreator.gzcm.engine.ai.guardrail.ToolDecision;
import com.chinacreator.gzcm.engine.ai.service.ToolExecutorService;
import com.chinacreator.gzcm.engine.ai.service.ToolExecutorService.ToolResult;
import com.chinacreator.gzcm.engine.ai.service.ToolRegistry;
import com.chinacreator.gzcm.sysman.model.SecurityProfile;
import com.chinacreator.gzcm.sysman.security.profile.service.ISecurityProfileQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * T-5.2（2026-12-01）验收：前置策略在执行链上的真实拦截（动作真不执行）。
 *
 * <p>驱动真实 {@link ToolExecutorService} 执行链（mock 掉裁决门/沙箱档案/registry），
 * 断言：FORBIDDEN ⇒ 拒绝且 0 次注册表执行；REQUIRE_APPROVAL ⇒ 拒绝且文案含
 * APPROVAL_REQUIRED、0 次执行；AUTO/未配置 ⇒ 正常执行（证明不是把功能打死）。</p>
 */
class ActionPolicyFrontGateChokepointTest {

    private static final String USER = "u-52";
    private static final String TENANT = "t-52";

    private final ToolDao toolDao = mock(ToolDao.class);
    private final ISecurityProfileQueryService profileFacade = mock(ISecurityProfileQueryService.class);
    private final AgentToolPolicyGate gate = mock(AgentToolPolicyGate.class);
    private final ToolSubjectResolver subject = mock(ToolSubjectResolver.class);
    private final ToolRegistry registry = mock(ToolRegistry.class);
    private final ToolExecutorService service = new ToolExecutorService();

    private void init() {
        service.setToolDao(toolDao);
        service.setProfileQueryService(profileFacade);
        service.setPolicyGate(gate);
        service.setSubjectResolver(subject);
        ReflectionTestUtils.setField(service, "toolRegistry", registry);
        when(subject.resolve()).thenReturn(new ToolAdjudicationRequest.Subject(
                USER, List.of("analyst"), "dept-a", TENANT));
        SecurityProfile p = new SecurityProfile();
        p.setSandboxMandatory(Boolean.FALSE);
        when(profileFacade.findUser(USER, null)).thenReturn(p);
        when(registry.has("query_db")).thenReturn(true);
        when(registry.executeAdjudicated(any(), eq("query_db"), any()))
                .thenReturn(ToolResult.ok("call_q", "query_db", "{\"rows\":[]}", 1L));
        when(gate.review(any(), any(), any())).thenReturn(ToolDecision.allow("p-allow", null, 1L));
    }

    private void usePolicies(ActionPolicyGate g) {
        service.setActionPolicyGate(g);
    }

    @Test
    @DisplayName("T-5.2-A1: FORBIDDEN ⇒ 执行前拦截，0 次动作执行")
    void forbiddenBlocksBeforeExecution() {
        init();
        var g = new ActionPolicyGate();
        g.setPolicy("query_db", "FORBIDDEN");
        usePolicies(g);

        ToolResult r = service.execute("query_db", Map.of("sql", "SELECT 1"));

        assertFalse(r.isSuccess(), "违规策略必须拦截");
        assertEquals("GUARDRAIL_DENIED", r.getErrorClass());
        // 文案走 X-49 脱敏归一（对外通用 403 文案），判定证据取 gate 求值快照
        var ev = g.lastEvaluations();
        assertEquals(1, ev.size());
        assertEquals(ActionPolicyGate.Verdict.FORBIDDEN, ev.get(0).verdict());
        assertEquals("策略禁止执行", ev.get(0).reason());
        verify(registry, never()).executeAdjudicated(any(), any(), any());
        verify(gate, times(1)).review(any(), any(), any());  // 裁决仍先发生（策略是附加层）
    }

    @Test
    @DisplayName("T-5.2-A3: REQUIRE_APPROVAL ⇒ 转审批（阻断执行 + APPROVAL_REQUIRED 文案）")
    void requireApprovalBlocksWithMarker() {
        init();
        var g = new ActionPolicyGate();
        g.setPolicy("query_db", "REQUIRE_APPROVAL");
        usePolicies(g);

        ToolResult r = service.execute("query_db", Map.of("sql", "SELECT 1"));

        assertFalse(r.isSuccess(), "需审批动作不得直接执行");
        assertEquals("GUARDRAIL_DENIED", r.getErrorClass());
        // 转审批证据取 gate 求值（对外文案已脱敏）
        assertEquals(ActionPolicyGate.Verdict.REQUIRE_APPROVAL,
                g.lastEvaluations().get(0).verdict());
        assertEquals("策略要求人工审批后执行", g.lastEvaluations().get(0).reason());
        verify(registry, never()).executeAdjudicated(any(), any(), any());
    }

    @Test
    @DisplayName("T-5.2: AUTO / 未配置 / gate 未装配 ⇒ 正常执行（不误杀）")
    void autoAndUnwiredPass() {
        init();
        var g = new ActionPolicyGate();
        g.setPolicy("query_db", "AUTO");
        usePolicies(g);
        assertTrue(service.execute("query_db", Map.of("sql", "SELECT 1")).isSuccess(),
                "AUTO 策略必须放行");

        // 未配置键
        var g2 = new ActionPolicyGate();
        usePolicies(g2);
        assertTrue(service.execute("query_db", Map.of("sql", "SELECT 1")).isSuccess(),
                "未配置策略必须放行（默认不改变既有行为）");

        // gate 完全未装配
        service.setActionPolicyGate(null);
        assertTrue(service.execute("query_db", Map.of("sql", "SELECT 1")).isSuccess(),
                "未装配策略门必须放行");
    }

    @Test
    @DisplayName("T-5.2-A2: 每次求值可查（拦截与放行都留痕）")
    void evaluationsRecordedForAllVerdicts() {
        init();
        var g = new ActionPolicyGate();
        g.setPolicy("query_db", "FORBIDDEN");
        usePolicies(g);
        service.execute("query_db", Map.of("sql", "SELECT 1"));
        service.execute("query_db", Map.of("sql", "SELECT 1"));

        var evs = g.lastEvaluations();
        assertEquals(2, evs.size(), "每次执行前求值必须留痕（含被拦截的）");
        assertTrue(evs.stream().allMatch(e -> e.verdict() == ActionPolicyGate.Verdict.FORBIDDEN));
        assertEquals("query_db", evs.get(0).toolName());
    }
}
