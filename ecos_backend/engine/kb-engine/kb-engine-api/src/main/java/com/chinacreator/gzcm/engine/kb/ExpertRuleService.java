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

    /** V394（只增不改）：按规则聚合执行统计（次数/命中/平均耗时/最近执行），规则中心详情抽屉消费。 */
    default List<Map<String, Object>> executionStats(int limit) {
        return List.of();
    }

    int batchImport(List<ExpertRule> rules);
}