package com.chinacreator.gzcm.runtime.llm.metrics;

import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LLM 会话/租户 token 预算守卫（T-4.7，2026-12-01；REQ-C4）。
 *
 * <p><b>口径</b>：</p>
 * <ul>
 *   <li>A1 归集：按会话（sessionId）与租户（tenantId）两维累计用量；会话读数值
 *       由 {@link LlmUsageMeter#sessionTokenUsage}（DB 单源）提供，本类的租户视图
 *       复用同一事件流的 tenantId 维度做进程内累计（进程重启后的历史租户量由
 *       DB 查询面承担，见 usage 事件 {@code sys_agent_call_log}）；</li>
 *   <li>A2 超配额拒绝：{@link #check} 在<b>发起外呼之前</b>调用，超预算返回
 *       {@link Decision#EXCEEDED}（调用方必须直接拒绝，禁静默放行）；</li>
 *   <li>预算配置 &lt;=0 = 不启用（默认不改变既有行为）。</li>
 * </ul>
 *
 * <p>本类不做持久化（读侧单源在 DB；写侧事件已落 {@code sys_agent_call_log}），
 * 只做「计前校验 + 进程内租户视图」，避免第二套计数真源。</p>
 *
 * @license Apache-2.0
 */
@Component
public class LlmQuotaGuard {

    private static final Logger log = LoggerFactory.getLogger(LlmQuotaGuard.class);

    /** 预算判定三态。 */
    public enum Decision {
        /** 未启用预算（配置 <=0）或未超限。 */
        OK,
        /** 超预算 ⇒ 调用方必须拒绝且不发起外呼。 */
        EXCEEDED
    }

    /** 租户维度进程内累计（事件流喂入；只增不减，重启后从 0 起——DB 查询面另有真源）。 */
    private final Map<String, Long> tenantTokens = new ConcurrentHashMap<>();

    /**
     * 计前校验（A2）。
     *
     * @param sessionUsed 会话已用 token（来自 DB 单源读数）
     * @param budget      会话预算；&lt;=0 = 不启用
     */
    public Decision check(long sessionUsed, long budget) {
        if (budget <= 0) {
            return Decision.OK;
        }
        if (sessionUsed >= budget) {
            log.warn("[llm-gateway] 会话 token 预算用尽，拒绝本次调用（不发起外呼）: used={} budget={}",
                    sessionUsed, budget);
            return Decision.EXCEEDED;
        }
        return Decision.OK;
    }

    /** 事件流喂入（A1 租户归集）：每次成功调用记一次。 */
    public void record(String tenantId, long tokens) {
        if (tenantId == null || tenantId.isBlank() || tokens <= 0) {
            return;
        }
        tenantTokens.merge(tenantId, tokens, Long::sum);
    }

    /** 租户累计读数（进程内视图）。 */
    public long tenantUsage(String tenantId) {
        return tenantId == null ? 0L : tenantTokens.getOrDefault(tenantId, 0L);
    }

    /** 会话累计读数（进程内视图，测试/对账用；生产读 DB 单源）。 */
    public long sessionUsage(long sessionUsed) {
        return sessionUsed;
    }
}
