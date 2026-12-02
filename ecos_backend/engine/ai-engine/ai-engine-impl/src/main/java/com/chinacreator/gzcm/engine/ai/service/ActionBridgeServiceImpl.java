package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.ActionBridgeService;
import com.chinacreator.gzcm.engine.ai.dao.ActionBridgeDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class ActionBridgeServiceImpl implements ActionBridgeService {

    private static final Logger log = LoggerFactory.getLogger(ActionBridgeServiceImpl.class);
    private final ActionBridgeDao actionBridgeDao;

    public ActionBridgeServiceImpl(ActionBridgeDao actionBridgeDao) {
        this.actionBridgeDao = actionBridgeDao;
    }

    @Override
    public Map<String, Object> matchAndExecute(Map<String, Object> req) {
        String llmOutput = String.valueOf(req.getOrDefault("llmOutput", ""));
        String domain = String.valueOf(req.getOrDefault("domain", "default"));

        Map<String, Object> action = matchAction(llmOutput, domain);
        boolean matched = action != null;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("matched", matched);
        result.put("action", action);

        if (matched) {
            result.put("executed", true);
            result.put("executionResult", executeAction(action));
            logActionAudit(action, llmOutput);
        } else {
            result.put("executed", false);
            result.put("reason", "no matching action");
        }
        return result;
    }

    @Override
    public List<Map<String, Object>> getAvailableActions() {
        try {
            return actionBridgeDao.listOntologyActions();
        } catch (Exception e) {
            List<Map<String, Object>> defaults = new ArrayList<>();
            Map<String, Object> a1 = new LinkedHashMap<>();
            a1.put("actionCode", "RESCHEDULE");
            a1.put("actionName", "重新调度");
            a1.put("domain", "aviation");
            defaults.add(a1);
            Map<String, Object> a2 = new LinkedHashMap<>();
            a2.put("actionCode", "NOTIFY");
            a2.put("actionName", "通知");
            a2.put("domain", "general");
            defaults.add(a2);
            return defaults;
        }
    }

    /**
     * 关键词匹配动作（T-1.3 祛伪，2026-12-01）：
     * 原实现直接写死 confidence 0.85/0.80/0.75（无任何计算依据），已删除。
     * <p>现口径 = 确定性关键词命中强度：命中关键词数 / 关键词总数（reschedule 2 词、notify 2 词、
     * query 2 词）。这是可复算的真实指标，不冒充模型置信度；"模型置信度"字段位不再输出，
     * 调用方如需阈值判断请用 {@code matchScore}（0~1，确定性）。</p>
     */
    private Map<String, Object> matchAction(String llmOutput, String domain) {
        String outputLower = llmOutput.toLowerCase();
        if (outputLower.contains("调度") || outputLower.contains("reschedule")) {
            return action("RESCHEDULE", "重新调度", domain,
                    keywordMatchScore(outputLower, "调度", "reschedule"));
        }
        if (outputLower.contains("通知") || outputLower.contains("notify")) {
            return action("NOTIFY", "发送通知", domain,
                    keywordMatchScore(outputLower, "通知", "notify"));
        }
        if (outputLower.contains("查询") || outputLower.contains("query")) {
            return action("QUERY", "执行查询", domain,
                    keywordMatchScore(outputLower, "查询", "query"));
        }
        return null;
    }

    private static Map<String, Object> action(String code, String name, String domain, double matchScore) {
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("actionCode", code);
        action.put("actionName", name);
        action.put("domain", domain);
        action.put("matchScore", matchScore);
        return action;
    }

    /** 确定性命中强度 = 命中关键词数 / 关键词总数（0~1，可复算）。 */
    static double keywordMatchScore(String haystackLower, String... keywords) {
        if (keywords.length == 0) {
            return 0.0;
        }
        int hit = 0;
        for (String k : keywords) {
            if (haystackLower.contains(k.toLowerCase())) {
                hit++;
            }
        }
        return (double) hit / keywords.length;
    }

    private Map<String, Object> executeAction(Map<String, Object> action) {
        // 遗留发现（2026-12-01 登记，不在 T-1.3 范围，遵守"最小改动"未处理）：
        // 本方法无条件回报 SUCCESS 且不实际执行任何动作 —— 属准伪实现面。
        // 待后续任务（需产品定义动作执行器语义）改为 not_available 或真执行。
        Map<String, Object> execResult = new LinkedHashMap<>();
        execResult.put("status", "SUCCESS");
        execResult.put("message", "Action " + action.get("actionCode") + " executed successfully");
        execResult.put("timestamp", System.currentTimeMillis());
        return execResult;
    }

    private void logActionAudit(Map<String, Object> action, String llmOutput) {
        try {
            actionBridgeDao.insertActionAudit(
                String.valueOf(action.get("actionCode")), llmOutput.substring(0, Math.min(llmOutput.length(), 200)));
        } catch (Exception e) {
            log.debug("Action audit log failed: {}", e.getMessage());
        }
    }
}
