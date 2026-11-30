package com.chinacreator.gzcm.engine.kb.task;

import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskExecutionPlan;
import com.chinacreator.gzcm.runtime.core.task.parser.ITaskParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 画像生成任务解析器 —— {@code KB_PROFILE_GENERATE} 的异步承流腿（<b>E5 修复，2026-11-28</b>）。
 *
 * <p><b>缺陷背景</b>：{@code KbProfileController#generate} 自 F04-14 起就 {@code submitTask(desc)}
 * 派发 {@code KB_PROFILE_GENERATE}（async=true），但全仓<b>从未注册</b>该 taskType 的
 * parser/executor——task 落库即 PENDING 恒不动（演练 §五 E5 实测）。
 * {@code KbDocIngestTaskRegistrar} 的注释还把它称作"先例"，实际那个先例只有派发腿、没有执行腿。</p>
 *
 * <p>本类 + {@link KbProfileGenerateTaskExecutor} + {@link KbProfileGenerateTaskRegistrar}
 * 按 {@code KbDocIngest*} 三件套同形补齐，使该端点真正闭环：
 * submit → parse（本类）→ execute → 画像 DRAFT 落库。</p>
 */
@Component
public class KbProfileGenerateTaskParser implements ITaskParser {

    private static final Logger log = LoggerFactory.getLogger(KbProfileGenerateTaskParser.class);

    /** 任务类型单源（Registrar / Executor / KbProfileController 均引用本常量）。 */
    public static final String TASK_TYPE = "KB_PROFILE_GENERATE";

    @Override
    public TaskExecutionPlan parse(TaskDescription taskDescription) throws TaskParseException {
        validate(taskDescription);

        TaskExecutionPlan plan = new TaskExecutionPlan();
        plan.setTaskId(taskDescription.getTaskId());

        TaskExecutionPlan.ExecutionStep step = new TaskExecutionPlan.ExecutionStep();
        step.setStepId("kb-profile-generate-step-1");
        step.setStepName("全维度分层取值 + 选择 + 画像 DRAFT 落库");
        step.setStepType(TASK_TYPE);
        step.setExecutor(TASK_TYPE);
        step.setOrder(0);
        step.setRequired(true);

        Map<String, Object> config = new HashMap<>();
        if (taskDescription.getParameters() != null) {
            config.putAll(taskDescription.getParameters());
        }
        step.setConfig(config);

        List<TaskExecutionPlan.ExecutionStep> steps = new ArrayList<>();
        steps.add(step);
        plan.setSteps(steps);
        plan.setContext(new HashMap<>(config));

        log.info("KbProfileGenerateTaskParser.parse: taskId={} metrics={} window={}~{}",
                taskDescription.getTaskId(), config.get("metricCodes"),
                config.get("windowFrom"), config.get("windowTo"));
        return plan;
    }

    @Override
    public boolean supports(String taskType) {
        return TASK_TYPE.equalsIgnoreCase(taskType);
    }

    @Override
    public void validate(TaskDescription taskDescription) throws TaskParseException {
        if (taskDescription == null) {
            throw new TaskParseException("TaskDescription cannot be null");
        }
        if (taskDescription.getTaskId() == null || taskDescription.getTaskId().isEmpty()) {
            throw new TaskParseException("Task ID is required");
        }
        if (!TASK_TYPE.equalsIgnoreCase(taskDescription.getTaskType())) {
            throw new TaskParseException("Unsupported task type: " + taskDescription.getTaskType()
                    + " (expected " + TASK_TYPE + ")");
        }
        Object metrics = taskDescription.getParameters() == null
                ? null : taskDescription.getParameters().get("metricCodes");
        if (!(metrics instanceof List<?> list) || list.isEmpty()) {
            throw new TaskParseException(TASK_TYPE + " requires non-empty parameter metricCodes");
        }
    }
}
