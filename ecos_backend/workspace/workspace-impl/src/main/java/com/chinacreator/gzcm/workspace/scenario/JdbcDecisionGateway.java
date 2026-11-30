package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@link DecisionGateway} 的本地实现（E-W5 修复，2026-11-30 正式演练）。
 *
 * <p><b>为什么需要它</b>：接口全仓零实现 ⇒ {@code ScenarioActionService.requireGateway()}
 * 恒抛 503「decision 底座网关未装配」，决策页行动表单任何输入都提交不了。演练要求「不漏项 +
 * 不假绿」，故补齐。</p>
 *
 * <p><b>落点选择（不新建第二套语义）</b>：写入既有表
 * {@code ecos_control.ecos_scenario_decision_record}——其列集与 {@link ActionProposal}
 * 一一对应（owner_user_id / due_date / approver_user_id / expected_impact / control_metric /
 * forecast_run_id / action_plan_json / compliance_verdict / proposed_by / accepted_by），
 * 说明该表本就为本场景设计，只是无写入方。本实现<b>只做登记</b>：不执行规则判定、不产生认知结论
 * （红线：kb/cognitive 各司其职），compliance_verdict 初值 {@code PENDING}，由审批动作推进为
 * {@code ACCEPTED}——即「治理动作可追踪」而非「合规结论由本层伪造」。</p>
 *
 * <p><b>R-24 说明</b>：接口注释称「HTTP/本地 bean 两态各一实现」。本实现取 <b>本地 bean</b> 态，
 * 落库于 workspace 自有可写表，不跨调 cognitive；若后续裁决改走 cognitive
 * {@code POST /api/v1/cognitive/decision/record}，替换本 Bean 即可（接口不变）。</p>
 */
@Component
public class JdbcDecisionGateway implements DecisionGateway {

    private static final Logger log = LoggerFactory.getLogger(JdbcDecisionGateway.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final WorkspaceDataDao dao;

    public JdbcDecisionGateway(WorkspaceDataDao dao) {
        this.dao = dao;
    }

    @Override
    public Map<String, Object> proposeAction(String scenarioId, ActionProposal proposal, String approverSubject) {
        String id = UUID.randomUUID().toString();
        String dueDate = proposal.getDueDate() != null
                ? proposal.getDueDate().format(DATE)
                : LocalDate.now().plusDays(30).format(DATE);
        BigDecimal impact = proposal.getExpectedImpact();
        // E-W5b：`forecast_run_id` 列为 VARCHAR(36)（既有 DDL，IR03 禁 ALTER），
        // 而 run id 生成式为 "run-"+UUID(36)=40 字符。此处去前缀存 36 位正文，
        // 并在 action_plan_json 中保留完整 runId 以备回链；不改 DDL、不丢信息。
        String fullRunId = proposal.getForecastRunId();
        String storedRunId = stripRunPrefix(fullRunId);
        String planJson = fullRunId == null ? proposal.getDescription()
                : "{\"forecastRunId\":\"" + fullRunId + "\",\"description\":\""
                + (proposal.getDescription() == null ? "" : proposal.getDescription().replace("\"", "\\\"")) + "\"}";
        dao.insertScenarioAction(
                id,
                scenarioId,
                storedRunId,
                proposal.getOwnerUserId(),
                dueDate,
                approverSubject,
                impact,
                proposal.getControlMetric(),
                planJson,
                approverSubject);
        log.info("行动提案已登记 scenario={} actionId={} owner={} due={} approver={}",
                scenarioId, id, proposal.getOwnerUserId(), dueDate, approverSubject);
        Map<String, Object> row = dao.findScenarioActionById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("actionId", id);
        out.put("status", "PROPOSED");
        out.put("record", row);
        return out;
    }

    @Override
    public Map<String, Object> approve(String actionId, String approverSubject) {
        int n = dao.acceptScenarioAction(actionId, approverSubject);
        if (n == 0) {
            throw new ActionValidationException(List.of("actionId"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("actionId", actionId);
        out.put("status", "ACCEPTED");
        out.put("acceptedBy", approverSubject);
        out.put("record", dao.findScenarioActionById(actionId));
        return out;
    }

    @Override
    public List<Map<String, Object>> listActions(String scenarioId) {
        return dao.listScenarioActions(scenarioId);
    }

    @Override
    public List<Map<String, Object>> listDecisions(String scenarioId) {
        // 决策与行动同源（本表即「场景决策记录」）；返回同一集合，字段含 compliance_verdict/accepted_by。
        return dao.listScenarioActions(scenarioId);
    }

    /** "run-<uuid>" → "<uuid>"；已是 36 位或空则原样。 */
    private static String stripRunPrefix(String runId) {
        if (runId == null) {
            return null;
        }
        String v = runId.startsWith("run-") ? runId.substring(4) : runId;
        return v.length() > 36 ? v.substring(0, 36) : v;
    }
}
