package com.chinacreator.gzcm.engine.kb;

import com.chinacreator.gzcm.engine.kb.model.ExpertRule;

import java.util.List;
import java.util.Map;

public interface ExpertRuleService {

    List<ExpertRule> listRules(String domain);

    ExpertRule getRule(String ruleId);

    ExpertRule createRule(ExpertRule rule);

    ExpertRule updateRule(String ruleId, ExpertRule rule);

    void deleteRule(String ruleId);

    Map<String, Object> executeRule(String ruleId, Map<String, Object> context);

    /** TASK-002⑥（只增不改）：规则执行记录（含规则版本、结果、错误码），新→旧。 */
    default List<Map<String, Object>> listExecutions(String ruleId, int limit) {
        return List.of();
    }

    int batchImport(List<ExpertRule> rules);
}