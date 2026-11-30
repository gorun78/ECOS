package com.chinacreator.gzcm.engine.kb.task;

import com.chinacreator.gzcm.engine.kb.service.profile.KbProfileService;
import com.chinacreator.gzcm.runtime.core.task.callback.ITaskStatusCallback;
import com.chinacreator.gzcm.runtime.core.task.executor.ITaskExecutor;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskExecutionPlan;
import com.chinacreator.gzcm.runtime.core.task.model.TaskStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 画像生成任务执行器 —— {@code KB_PROFILE_GENERATE} 的执行腿（<b>E5 修复，2026-11-28</b>）。
 *
 * <p>把 {@link KbProfileService#generate} 接入 runtime-task 生命周期。多次指标（
 * {@code metricCodes} 可多条）逐条生成，每条落一行 DRAFT 画像；任一指标失败即整体失败
 * （不吞、不半成功——半成功会让调用方看到"部分画像"却不知缺哪个）。</p>
 *
 * <p><b>为什么参数从 plan 取而不是从 Controller 传</b>：runtime-task 的执行是异步的，
 * Controller 早已返回 202；执行期唯一可信来源是落库的 {@code TaskDescription.parameters}
 * （经 parser 搬进 step.config / plan.context）。</p>
 */
@Component
public class KbProfileGenerateTaskExecutor implements ITaskExecutor {

    private static final Logger log = LoggerFactory.getLogger(KbProfileGenerateTaskExecutor.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final KbProfileService profileService;

    public KbProfileGenerateTaskExecutor(KbProfileService profileService) {
        this.profileService = profileService;
    }

    @Override
    public String execute(TaskExecutionPlan plan, ITaskStatusCallback callback) throws TaskExecutionException {
        if (plan == null || plan.getSteps() == null || plan.getSteps().isEmpty()) {
            throw new TaskExecutionException("KB_PROFILE_GENERATE execution plan has no steps");
        }
        TaskExecutionPlan.ExecutionStep step = plan.getSteps().get(0);
        String taskId = plan.getTaskId();

        List<String> metricCodes = readList(step, plan, "metricCodes");
        if (metricCodes.isEmpty()) {
            throw new TaskExecutionException("KB_PROFILE_GENERATE missing metricCodes in plan config/context");
        }
        Map<String, String> dims = readStringMap(step, plan, "dims");
        String windowFrom = readParam(step, plan, "windowFrom");
        String windowTo = readParam(step, plan, "windowTo");
        String actor = readParam(step, plan, "createdBy");
        if (actor == null || actor.isBlank()) {
            actor = "kb-profile-task";
        }

        log.info("KbProfileGenerateTaskExecutor.start: taskId={} metrics={} window={}~{}",
                taskId, metricCodes, windowFrom, windowTo);

        List<Map<String, Object>> generated = new ArrayList<>(metricCodes.size());
        int done = 0;
        for (String metricCode : metricCodes) {
            if (callback != null) {
                callback.onProgressUpdate(taskId,
                        (int) Math.round(95.0 * done / metricCodes.size()),
                        "生成画像: " + metricCode);
            }
            try {
                KbProfileService.Generated g = profileService.generate(
                        metricCode, dims, windowFrom, windowTo, "default", taskId, actor);
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("metricCode", metricCode);
                one.put("profileId", g.row().getId());
                one.put("profileKey", g.row().getProfileKey());
                one.put("sampleCount", g.row().getSampleCount());
                one.put("status", g.row().getStatus());
                generated.add(one);
            } catch (Exception e) {
                // 整体失败：不让调用方看到「部分画像」而不知缺哪个（E5 修复的诚实口径）
                log.error("KbProfileGenerateTaskExecutor.failed: taskId={} metric={} err={}",
                        taskId, metricCode, e.getMessage(), e);
                if (callback != null) {
                    callback.onTaskComplete(taskId, false, null, "指标 " + metricCode + " 生成失败: " + e.getMessage());
                    callback.onError(taskId, e.getMessage(), null);
                }
                throw new TaskExecutionException(
                        "KB_PROFILE_GENERATE 指标 " + metricCode + " 失败: " + e.getMessage(), e);
            }
            done++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("taskId", taskId);
        result.put("generated", generated);
        result.put("count", generated.size());
        String json = toJson(result);
        if (callback != null) {
            callback.onProgressUpdate(taskId, 95, "画像生成完成，回报结果");
            callback.onTaskComplete(taskId, true, json, null);
        }
        log.info("KbProfileGenerateTaskExecutor.done: taskId={} count={}", taskId, generated.size());
        return json;
    }

    @Override
    public void cancel(String taskId) throws TaskExecutionException {
        throw new TaskExecutionException("KB_PROFILE_GENERATE 不支持运行中取消");
    }

    @Override
    public void pause(String taskId) throws TaskExecutionException {
        throw new TaskExecutionException("KB_PROFILE_GENERATE 不支持暂停");
    }

    @Override
    public void resume(String taskId) throws TaskExecutionException {
        throw new TaskExecutionException("KB_PROFILE_GENERATE 不支持恢复");
    }

    @Override
    public TaskStatus getStatus(String taskId) throws TaskExecutionException {
        TaskStatus status = new TaskStatus();
        status.setTaskId(taskId);
        status.setStatus(TaskStatus.Status.RUNNING);
        return status;
    }

    // ── 参数读取（step.config 优先、plan.context 回退，与 KbDocIngestTaskExecutor 同形态）──

    private static Object readRaw(TaskExecutionPlan.ExecutionStep step, TaskExecutionPlan plan, String key) {
        if (step.getConfig() != null && step.getConfig().containsKey(key)) {
            return step.getConfig().get(key);
        }
        if (plan.getContext() != null && plan.getContext().containsKey(key)) {
            return plan.getContext().get(key);
        }
        return null;
    }

    private static String readParam(TaskExecutionPlan.ExecutionStep step, TaskExecutionPlan plan, String key) {
        Object v = readRaw(step, plan, key);
        return v == null ? null : String.valueOf(v);
    }

    @SuppressWarnings("unchecked")
    private static List<String> readList(TaskExecutionPlan.ExecutionStep step, TaskExecutionPlan plan, String key) {
        Object v = readRaw(step, plan, key);
        if (!(v instanceof List<?> list)) {
            // 单值兜底：TaskDescription.parameters 经 JSON 落库再读回时可能是字符串
            if (v == null || String.valueOf(v).isBlank()) {
                return List.of();
            }
            return List.of(String.valueOf(v));
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object o : list) {
            if (o != null && !String.valueOf(o).isBlank()) {
                out.add(String.valueOf(o));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> readStringMap(TaskExecutionPlan.ExecutionStep step,
                                                     TaskExecutionPlan plan, String key) {
        Object v = readRaw(step, plan, key);
        if (!(v instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
            }
        }
        return out;
    }

    private static String toJson(Object result) {
        try {
            return MAPPER.writeValueAsString(result);
        } catch (Exception e) {
            log.warn("KB_PROFILE_GENERATE 结果序列化失败: {}", e.getMessage());
            return "{\"count\":0}";
        }
    }
}
