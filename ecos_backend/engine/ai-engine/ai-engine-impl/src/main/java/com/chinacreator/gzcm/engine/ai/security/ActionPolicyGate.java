package com.chinacreator.gzcm.engine.ai.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 策略前置拦截（T-5.2，2026-12-01；REQ-C2）。
 *
 * <p><b>三态策略</b>（与任务卡「允许自动/需审批/禁止」对应）：</p>
 * <ul>
 *   <li>{@link Verdict#AUTO}：自动放行（默认，未配置时行为不变）；</li>
 *   <li>{@link Verdict#REQUIRE_APPROVAL}：转入审批流（动作不执行，返回审批提示）；</li>
 *   <li>{@link Verdict#FORBIDDEN}：执行前拦截（动作不执行）。</li>
 * </ul>
 *
 * <p><b>策略表达</b>：键 = 工具名（精确）或 {@code *}（兜底）；值 = 三态串。
 * 由运维经配置面下发（{@link #setPolicy(String, String)}）；求值结果逐条可查
 * （{@link #lastEvaluations()} 供台账落证，A2）。</p>
 *
 * <p><b>求值纪律</b>：任何非法策略值一律按 FORBIDDEN（fail-closed）；未配置键按 AUTO
 * （保持既有行为，策略面是附加约束不是默认拒绝层——默认拒绝仍由 AgentToolPolicyGate 承担）。</p>
 *
 * @license Apache-2.0
 */
public class ActionPolicyGate {

    private static final Logger log = LoggerFactory.getLogger(ActionPolicyGate.class);

    /** 策略三态。 */
    public enum Verdict {
        AUTO, REQUIRE_APPROVAL, FORBIDDEN
    }

    /** 求值结果（入台账用）。 */
    public record Evaluation(String toolName, Verdict verdict, String policyKey, String reason) {
        public Map<String, Object> toLedgerEntry() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("stage", "action_policy");
            m.put("tool", toolName);
            m.put("verdict", verdict.name());
            m.put("policyKey", policyKey);
            m.put("reason", reason == null ? "" : reason);
            return m;
        }
    }

    /** 工具名 → 策略原文（大小写不敏感）。 */
    private final Map<String, String> policies = new ConcurrentHashMap<>();
    /** 最近求值（环形上限 100，供台账/诊断；非持久真源——持久面在决策台账）。 */
    private final List<Evaluation> recent = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private static final int RECENT_MAX = 100;

    /** 下发/覆盖一条策略。 */
    public void setPolicy(String toolName, String policy) {
        if (toolName == null || toolName.isBlank()) {
            return;
        }
        if (policy == null || policy.isBlank()) {
            policies.remove(toolName.toLowerCase(Locale.ROOT));
        } else {
            policies.put(toolName.toLowerCase(Locale.ROOT), policy.trim().toUpperCase(Locale.ROOT));
        }
    }

    /** 清空（测试/热更新）。 */
    public void clear() {
        policies.clear();
    }

    /**
     * 求值（执行前调用）：精确键优先，{@code *} 兜底，未配置 ⇒ AUTO。
     */
    public Evaluation evaluate(String toolName) {
        String key = toolName == null ? "" : toolName.toLowerCase(Locale.ROOT);
        String raw = policies.get(key);
        String policyKey = key;
        if (raw == null) {
            raw = policies.get("*");
            policyKey = "*";
        }
        Verdict v;
        String reason;
        if (raw == null) {
            v = Verdict.AUTO;
            reason = "未配置前置策略（默认自动放行）";
        } else {
            switch (raw) {
                case "AUTO" -> {
                    v = Verdict.AUTO;
                    reason = "策略允许自动执行";
                }
                case "REQUIRE_APPROVAL" -> {
                    v = Verdict.REQUIRE_APPROVAL;
                    reason = "策略要求人工审批后执行";
                }
                case "FORBIDDEN" -> {
                    v = Verdict.FORBIDDEN;
                    reason = "策略禁止执行";
                }
                default -> {
                    // fail-closed：非法策略值按禁止处理（不猜意图）
                    v = Verdict.FORBIDDEN;
                    reason = "策略值非法（" + raw + "），按禁止处理（fail-closed）";
                }
            }
        }
        Evaluation ev = new Evaluation(toolName, v, policyKey, reason);
        recent.add(ev);
        if (recent.size() > RECENT_MAX) {
            recent.remove(0);
        }
        if (v != Verdict.AUTO) {
            log.info("[action-policy] {} ⇒ {}（key={}）", toolName, v, policyKey);
        }
        return ev;
    }

    /** 最近求值快照（A2 可查）。 */
    public List<Evaluation> lastEvaluations() {
        synchronized (recent) {
            return List.copyOf(recent);
        }
    }
}
