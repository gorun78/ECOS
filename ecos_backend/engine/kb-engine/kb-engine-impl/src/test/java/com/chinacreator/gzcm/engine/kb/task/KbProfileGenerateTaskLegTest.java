package com.chinacreator.gzcm.engine.kb.task;

import com.chinacreator.gzcm.engine.kb.service.profile.KbProfileService;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskExecutionPlan;
import com.chinacreator.gzcm.runtime.core.task.service.ITaskManagementService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E5 回归门禁（2026-11-28）：{@code KB_PROFILE_GENERATE} 必须真的注册进 runtime-task。
 *
 * <p><b>缺陷背景</b>：{@code KbProfileController#generate} 一直 submitTask 派发本类型，
 * 但全仓零 parser / 零 executor / 零 registrar ⇒ 任务落库恒 PENDING，调用方拿 202 后
 * 永远收不到结果（演练 §五 E5 实测；同族缺陷 E23 修的是"没有派发器"，本条是
 * "派发了却没人执行"——两种形态，各需独立门禁）。</p>
 *
 * <p>钉三件事：① Parser 只认本类型且 <b>metricCodes 空即拒</b>；
 * ② Executor 逐指标调 {@code KbProfileService.generate}，任一失败整体失败（不半成功）；
 * ③ Registrar 用 Parser.TASK_TYPE 单源注册双件。</p>
 */
@ExtendWith(MockitoExtension.class)
class KbProfileGenerateTaskLegTest {

    @Mock
    private KbProfileService profileService;
    @Mock
    private ITaskManagementService taskManagementService;

    private static TaskDescription description(Map<String, Object> params) {
        TaskDescription d = new TaskDescription();
        d.setTaskId("kbpg-test-1");
        d.setTaskType(KbProfileGenerateTaskParser.TASK_TYPE);
        d.setParameters(params);
        return d;
    }

    private static Map<String, Object> baseParams() {
        Map<String, Object> p = new HashMap<>();
        p.put("metricCodes", List.of("collection_amount"));
        p.put("dims", Map.of("region", "east"));
        p.put("windowFrom", "2025-01");
        p.put("windowTo", "2025-06");
        return p;
    }

    @Test
    @DisplayName("Parser：只认 KB_PROFILE_GENERATE，metricCodes 空即拒（缺参任务禁烧成永失败执行）")
    void parserRejectsMissingMetricCodes() {
        KbProfileGenerateTaskParser parser = new KbProfileGenerateTaskParser();

        assertTrue(parser.supports("kb_profile_generate"), "类型匹配应大小写不敏感");
        assertThrows(KbProfileGenerateTaskParser.TaskParseException.class,
                () -> parser.parse(description(Map.of())),
                "无 metricCodes 必须拒绝");
        assertThrows(KbProfileGenerateTaskParser.TaskParseException.class,
                () -> parser.parse(description(new HashMap<>(Map.of("metricCodes", List.of())) )),
                "空 metricCodes 必须拒绝");
    }

    @Test
    @DisplayName("Parser → Plan：参数搬进 step.config 与 context，执行腿异步只能从这里取")
    void parserCarriesParametersIntoPlan() throws Exception {
        TaskExecutionPlan plan = new KbProfileGenerateTaskParser().parse(description(baseParams()));

        assertEquals("kbpg-test-1", plan.getTaskId());
        assertEquals(1, plan.getSteps().size());
        assertEquals(KbProfileGenerateTaskParser.TASK_TYPE, plan.getSteps().get(0).getExecutor());
        assertEquals(List.of("collection_amount"), plan.getSteps().get(0).getConfig().get("metricCodes"));
        assertEquals("2025-01", plan.getContext().get("windowFrom"));
    }

    @Test
    @DisplayName("Executor：逐指标生成，任一失败整体失败（禁半成功让调用方不知缺哪个）")
    void executorFailsWholeTaskWhenAnyMetricFails() throws Exception {
        // 首个指标返回真实 DO（否则 g.row().getId() NPE，失败会提前发生在第一个指标上，
        // 测不到「前面成功、后面失败」这条真正的半成功风险路径）
        com.chinacreator.gzcm.engine.kb.service.profile.KbProfileDO okRow =
                new com.chinacreator.gzcm.engine.kb.service.profile.KbProfileDO();
        okRow.setId("prof-ok");
        okRow.setProfileKey("collection_amount|east");
        okRow.setSampleCount(10);
        okRow.setStatus("DRAFT");
        when(profileService.generate(eq("ok_metric"), any(), any(), any(), any(), any(), any()))
                .thenReturn(new KbProfileService.Generated(okRow, null));
        when(profileService.generate(eq("bad_metric"), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("取数链断"));

        KbProfileGenerateTaskExecutor executor = new KbProfileGenerateTaskExecutor(profileService);
        Map<String, Object> params = baseParams();
        params.put("metricCodes", List.of("ok_metric", "bad_metric"));
        TaskExecutionPlan plan = new KbProfileGenerateTaskParser().parse(description(params));

        assertThrows(KbProfileGenerateTaskExecutor.TaskExecutionException.class,
                () -> executor.execute(plan, null),
                "第二个指标失败必须整体失败，不得返回部分成功");
    }

    @Test
    @DisplayName("Registrar：用 Parser.TASK_TYPE 单源注册 executor + parser 双件")
    void registrarRegistersBothLegsWithSingleSourceType() {
        KbProfileGenerateTaskExecutor executor = new KbProfileGenerateTaskExecutor(profileService);
        KbProfileGenerateTaskParser parser = new KbProfileGenerateTaskParser();

        new KbProfileGenerateTaskRegistrar(taskManagementService, executor, parser).register();

        verify(taskManagementService).registerExecutor(KbProfileGenerateTaskParser.TASK_TYPE, executor);
        verify(taskManagementService).registerParser(KbProfileGenerateTaskParser.TASK_TYPE, parser);
    }
}
