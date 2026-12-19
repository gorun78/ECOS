package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.engine.kb.ExpertRuleService;
import com.chinacreator.gzcm.engine.kb.dao.RuleExecutionLogDao;
import com.chinacreator.gzcm.engine.kb.model.ExpertRule;
import com.chinacreator.gzcm.engine.kb.repository.ExpertRuleMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 专家规则服务 — TASK-001/TASK-002 整改后形态。
 *
 * <p><b>TASK-001</b>：条件求值委托 {@link RuleConditionEvaluator}（受控 SpEL 只读沙箱），
 * 不再「非空即命中」。失败与未命中分离：求值异常返回 {@code errorCode}/{@code error}，
 * {@code fired=false} 且 {@code status=ERROR}；正常求值 {@code status=EVALUATED}。</p>
 *
 * <p><b>TASK-002</b>：执行结果带规则版本（{@code expert_rule.updated_at} 毫秒值作
 * 版本指纹——表中无独立 version 列，用更新时间戳唯一标识规则定义快照），
 * 且执行记录落 {@code ecos_knowledge.rule_execution_log}（DDL V385），
 * 支持执行结果反查规则版本；删除规则不删执行记录（历史可追溯）。</p>
 */
@Service
public class ExpertRuleServiceImpl implements ExpertRuleService {

    private static final Logger log = LoggerFactory.getLogger(ExpertRuleServiceImpl.class);

    private final ExpertRuleMapper ruleMapper;
    private final RuleConditionEvaluator conditionEvaluator;
    private final RuleExecutionLogDao executionLogDao;
    /** V394：创建后自动登记资产目录（可选注入，单测不装）。 */
    private KnowledgeAssetRegistryService assetRegistry;

    public ExpertRuleServiceImpl(ExpertRuleMapper ruleMapper,
                                 RuleConditionEvaluator conditionEvaluator,
                                 RuleExecutionLogDao executionLogDao) {
        this.ruleMapper = ruleMapper;
        this.conditionEvaluator = conditionEvaluator;
        this.executionLogDao = executionLogDao;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAssetRegistry(KnowledgeAssetRegistryService assetRegistry) {
        this.assetRegistry = assetRegistry;
    }

    @Override
    public List<ExpertRule> listRules(String domain) {
        return domain != null ? ruleMapper.findByDomain(domain) : ruleMapper.findAll();
    }

    @Override
    public ExpertRule getRule(String ruleId) {
        return ruleMapper.findById(ruleId);
    }

    @Override
    public ExpertRule createRule(ExpertRule rule) {
        validateConditionOrThrow(rule.getCondition());
        if (rule.getId() == null) rule.setId(UUID.randomUUID().toString());
        rule.setCreatedAt(System.currentTimeMillis());
        rule.setUpdatedAt(System.currentTimeMillis());
        ruleMapper.insert(rule);
        log.info("Created expert rule: {} [{}]", rule.getId(), rule.getName());
        if (assetRegistry != null) {
            assetRegistry.autoRegisterQuietly("RULE", rule.getName(),
                    blankDomain(rule.getDomain()), "RULE", rule.getId());
        }
        return rule;
    }

    private static String blankDomain(String domain) {
        return domain == null || domain.isBlank() ? "default" : domain;
    }

    @Override
    public ExpertRule updateRule(String ruleId, ExpertRule rule) {
        if (rule.getCondition() != null && !rule.getCondition().isBlank()) {
            validateConditionOrThrow(rule.getCondition());
        }
        rule.setId(ruleId);
        rule.setUpdatedAt(System.currentTimeMillis());
        ruleMapper.update(rule);
        return ruleMapper.findById(ruleId);
    }

    @Override
    public void deleteRule(String ruleId) {
        ruleMapper.deleteById(ruleId);
        log.info("Deleted expert rule: {}", ruleId);
    }

    /**
     * 执行规则（TASK-001/002）。
     *
     * <p>返回键面：{@code ruleId / ruleVersion / fired / output / executionTimeMs /
     * status(EVALUATED|ERROR) / errorCode / error / executedAt / executionId}。
     * 与历史键面兼容（历史调用方只读 ruleId/fired/output/executionTimeMs）。</p>
     */
    @Override
    public Map<String, Object> executeRule(String ruleId, Map<String, Object> context) {
        ExpertRule rule = ruleMapper.findById(ruleId);
        if (rule == null) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", "Rule not found: " + ruleId);
            err.put("status", "ERROR");
            err.put("errorCode", "RULE-NOT-FOUND");
            return err;
        }
        if (!rule.isEnabled()) {
            Map<String, Object> out = baseResult(rule);
            out.put("fired", false);
            out.put("status", "DISABLED");
            out.put("reason", "规则已停用（enabled=false），不参与执行");
            return out;
        }

        long start = System.currentTimeMillis();
        String ruleVersion = String.valueOf(rule.getUpdatedAt());
        Map<String, Object> out = baseResult(rule);
        String errorCode = null;
        String error = null;
        boolean fired = false;
        String status;
        try {
            // 白名单 = 上下文实有键（无独立字段授权表；上下文由调用方按场景收窄）
            RuleConditionEvaluator.Result r = conditionEvaluator.evaluate(
                    rule.getCondition(), context, context == null ? Set.of() : context.keySet());
            fired = r.isFired();
            status = "EVALUATED";
            out.put("normalizedCondition", r.getNormalizedExpression());
            out.put("evaluatedVars", r.getEvaluatedVars());
            if (fired) {
                out.put("action", rule.getAction());
                out.put("context", context);
            }
        } catch (RuleConditionEvaluator.RuleEvaluationException e) {
            errorCode = e.getErrorCode();
            error = e.getMessage();
            status = "ERROR";
            log.warn("Rule {} evaluation failed [{}]: {}", ruleId, errorCode, error);
        } catch (RuntimeException e) {
            errorCode = RuleConditionEvaluator.ERR_EVAL;
            error = e.getMessage();
            status = "ERROR";
            log.error("Rule {} evaluation crashed: {}", ruleId, error, e);
        }
        long elapsed = System.currentTimeMillis() - start;

        out.put("fired", fired);
        out.put("status", status);
        out.put("executionTimeMs", elapsed);
        if (errorCode != null) {
            out.put("errorCode", errorCode);
            out.put("error", error);
        }
        // TASK-002⑦：执行记录（含规则版本/输入摘要/结果/耗时/错误），失败不吞
        try {
            String executionId = UUID.randomUUID().toString();
            executionLogDao.insert(executionId, rule.getId(), rule.getName(), ruleVersion,
                    summarize(context), fired, status, errorCode, error, elapsed);
            out.put("executionId", executionId);
        } catch (RuntimeException e) {
            log.error("Rule execution log write failed for rule {}: {}", ruleId, e.getMessage(), e);
            out.put("logPersisted", false);
        }
        return out;
    }

    @Override
    public int batchImport(List<ExpertRule> rules) {
        int count = 0;
        for (ExpertRule rule : rules) {
            validateConditionOrThrow(rule.getCondition());
            if (rule.getId() == null) rule.setId(UUID.randomUUID().toString());
            rule.setCreatedAt(System.currentTimeMillis());
            rule.setUpdatedAt(System.currentTimeMillis());
            ruleMapper.insert(rule);
            count++;
        }
        log.info("Batch imported {} expert rules", count);
        return count;
    }

    @Override
    public List<Map<String, Object>> listExecutions(String ruleId, int limit) {
        return executionLogDao.listByRule(ruleId, limit);
    }

    @Override
    public List<Map<String, Object>> executionStats(int limit) {
        return executionLogDao.statsByRule(limit);
    }

    /** 创建/更新/导入前置校验：表达式必须可解析（非法表达式拒绝入库存假规则）。 */
    private void validateConditionOrThrow(String condition) {
        String syntaxError = conditionEvaluator.checkSyntax(condition);
        if (syntaxError != null) {
            throw new IllegalArgumentException("RULE-EXPR-001: " + syntaxError);
        }
    }

    private Map<String, Object> baseResult(ExpertRule rule) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ruleId", rule.getId());
        out.put("ruleVersion", String.valueOf(rule.getUpdatedAt()));
        out.put("executedAt", System.currentTimeMillis());
        return out;
    }

    /** 输入上下文摘要（截断 512 字符，防日志膨胀；完整上下文不落执行表）。 */
    private String summarize(Map<String, Object> context) {
        if (context == null) {
            return "{}";
        }
        String s = context.toString();
        return s.length() <= 512 ? s : s.substring(0, 512) + "…";
    }
}
