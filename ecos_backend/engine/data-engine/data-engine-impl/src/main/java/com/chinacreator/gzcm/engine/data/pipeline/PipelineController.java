package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.exception.BusinessException;
import com.chinacreator.gzcm.common.exception.NotFoundException;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskStatus;
import com.chinacreator.gzcm.runtime.core.task.service.ITaskManagementService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Pipeline Controller — Pipeline 定义管理与执行。
 * <p>
 * 8 端点出入参全部强类型（XxxSaveDTO / XxxVO / XxxQuery 命名），统一 {@code ApiResponse<T>}。
 * 执行入口走 runtime-task（ITaskManagementService.submitTask + executeTask 分步调用），
 * 返回 taskId 供前端轮询 getTaskStatus(taskId)；执行前置 ABAC 裁决（架构铁律 §2.4）。
 *
 * @author DataBridge Datanet Team
 */
@RestController
@RequestMapping("/api/v1/pipeline")
public class PipelineController {

    private static final Logger log = LoggerFactory.getLogger(PipelineController.class);
    private final PipelineService pipelineService;
    private final PipelineRepository repository;
    private final ITaskManagementService taskManagementService;
    private final PipelineSecurityService securityService;
    private final PipelineNodeTypesService nodeTypesService;
    private final PipelineTrialService trialService;
    private final PipelineTemplateService templateService;

    public PipelineController(PipelineService pipelineService,
                              PipelineRepository repository,
                              ITaskManagementService taskManagementService,
                              PipelineSecurityService securityService,
                              PipelineNodeTypesService nodeTypesService,
                              PipelineTrialService trialService,
                              PipelineTemplateService templateService) {
        this.pipelineService = pipelineService;
        this.repository = repository;
        this.taskManagementService = taskManagementService;
        this.securityService = securityService;
        this.nodeTypesService = nodeTypesService;
        this.trialService = trialService;
        this.templateService = templateService;
    }

    // ── 0a. 单节点试跑（编辑器内算子级验证，纯内存、无写入副作用） ──

    /**
     * POST /api/v1/pipeline/trial
     * 对单个纯内存算子做「输入样例 → 输出样例」验证；写节点/源节点显式拒绝。
     */
    @PostMapping("/trial")
    public ApiResponse<PipelineTrialVO> trialNode(@RequestBody PipelineTrialDTO dto) {
        return ApiResponse.success("试跑完成", trialService.trial(dto));
    }

    // ── 0b. 管道模板目录（静态单源，前端「从模板新建」） ──

    /**
     * GET /api/v1/pipeline/templates
     * 返回预置模板（RAW 采集 / CURATED 清洗 / APPLICATION 聚合 / 非结构化解析）。
     */
    @GetMapping("/templates")
    public ApiResponse<List<PipelineTemplateVO>> listTemplates() {
        return ApiResponse.success("查询成功", templateService.listTemplates());
    }

    // ── 0. 节点类型目录（元数据，强类型 VO） ──────────────

    /**
     * GET /api/v1/pipeline/node-types
     * 返回可用节点类型清单（type/code/name/icon/类别/属性 schema/必填字段/可用版本），
     * 与执行器 switch 同源（架构铁律 §4.8.2），供前端节点面板渲染。
     */
    @GetMapping("/node-types")
    public ApiResponse<PipelineNodeTypesVO> getNodeTypes() {
        return ApiResponse.success("查询成功", nodeTypesService.listNodeTypes());
    }

    // ── 1. 创建 Pipeline 定义 ──────────────────────────

    @PostMapping("/definitions")
    public ApiResponse<PipelineVO> createDefinition(@RequestBody PipelineSaveDTO dto) {
        PipelineDefinition def = pipelineService.createDefinition(dto);
        PipelineVO vo = pipelineService.toVO(def, true);
        return ApiResponse.success("Pipeline 定义创建成功", vo);
    }

    // ── 2. Pipeline 定义列表（摘要，不含 nodes） ──────────

    @GetMapping("/definitions")
    public ApiResponse<List<PipelineVO>> listDefinitions() {
        List<PipelineVO> result = pipelineService.listDefinitions().stream()
                .map(def -> pipelineService.toVO(def, false))
                .collect(Collectors.toList());
        return ApiResponse.success("查询成功", result);
    }

    // ── 3. Pipeline 定义详情（全量 nodes，供前端画布渲染） ──

    @GetMapping("/definitions/{id}")
    public ApiResponse<PipelineVO> getDefinition(@PathVariable String id) {
        PipelineDefinition def = pipelineService.getDefinition(id);
        return ApiResponse.success("查询成功", pipelineService.toVO(def, true));
    }

    // ── 4. 更新 Pipeline 定义 ────────────────────────────

    @PutMapping("/definitions/{id}")
    public ApiResponse<PipelineVO> updateDefinition(@PathVariable String id,
                                                    @RequestBody PipelineSaveDTO dto) {
        PipelineDefinition def = pipelineService.updateDefinition(id, dto);
        return ApiResponse.success("Pipeline 定义更新成功", pipelineService.toVO(def, true));
    }

    // ── 5. 删除 Pipeline 定义（逻辑删除 → ARCHIVED） ──────

    @DeleteMapping("/definitions/{id}")
    public ApiResponse<Void> deleteDefinition(@PathVariable String id) {
        pipelineService.deleteDefinition(id);
        return ApiResponse.success("Pipeline 定义已删除", null);
    }

    // ── 6. 执行 Pipeline（走 runtime-task 全闭环） ──────

    /**
     * POST /api/v1/pipeline/definitions/{id}/execute
     *
     * <p><b>执行契约（PMO-75 批2-T1，裁决 R-1）：提交即返回，异步执行。</b>
     * 响应语义 = 「已接受提交」（HTTP 返回 {@code taskId}，不等待执行完成）；
     * 执行进度/终态由 {@code GET /tasks/{taskId}/status} 轮询获取
     * （{@code QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED} 由 runtime-task 承载）。
     * 原实现 {@code async=false} + 立即 {@code executeTask} 会在 HTTP 线程跑完整执行时长，
     * 与注释「返回 taskId 供前端轮询」自相矛盾；现统一为异步派发
     * （runtime-task #15：{@code async=true} ⇒ 提交即交给派发池，不阻塞调用方）。
     */
    @PostMapping("/definitions/{id}/execute")
    public ApiResponse<PipelineTaskStatusVO> executeDefinition(@PathVariable String id) {
        // T3: 执行前置 ABAC 裁决（security-engine 不可用默认 DENY）
        pipelineService.checkAbacBeforeExecute(id);

        // PMO-75 批2-T4：执行幂等互斥——同一定义已有 PENDING/RUNNING 执行时不再重复提交。
        // 以 DB 活跃执行计数为裁判（多实例语义一致）；重复点击返回 409 语义而非再起一份执行。
        long active = repository.countActiveExecutions(id);
        if (active > 0) {
            throw new BusinessException("该 Pipeline 已有正在运行的执行（active=" + active
                    + "），请等待其结束后再提交，或改用执行历史查询结果");
        }

        TaskDescription desc = new TaskDescription();
        desc.setTaskType("PIPELINE");
        desc.setTaskName("Pipeline-" + id);
        Map<String, Object> params = new HashMap<>();
        params.put("definitionId", id);
        desc.setParameters(params);
        desc.setAsync(true); // 提交即返回；执行在 runtime-task 派发池，前端轮询 /tasks/{taskId}/status

        try {
            String taskId = taskManagementService.submitTask(desc);

            PipelineTaskStatusVO vo = new PipelineTaskStatusVO();
            vo.setTaskId(taskId);
            fillTaskStatus(vo, taskId);

            // 异步审计（不阻塞；主体取入口请求真实用户，PMO-75 批1-T3）
            securityService.auditWriteAsCurrentUser("PIPELINE_EXECUTE", id);
            return ApiResponse.success("Pipeline 执行已提交（异步），请轮询 /tasks/{taskId}/status", vo);
        } catch (ITaskManagementService.TaskManagementException e) {
            log.error("执行 Pipeline 提交失败: id={}, error={}", id, e.getMessage(), e);
            throw new BusinessException("执行 Pipeline 失败: " + e.getMessage());
        }
    }

    // ── 7. 查询 runtime-task 状态（前端轮询） ────────────

    @GetMapping("/tasks/{taskId}/status")
    public ApiResponse<PipelineTaskStatusVO> getTaskStatus(@PathVariable String taskId) {
        TaskStatus status;
        try {
            status = taskManagementService.getTaskStatus(taskId);
        } catch (ITaskManagementService.TaskManagementException e) {
            log.warn("查询任务状态失败: taskId={}, error={}", taskId, e.getMessage());
            throw new NotFoundException("任务状态不存在: " + taskId);
        }
        if (status == null) {
            throw new NotFoundException("任务状态不存在: " + taskId);
        }
        PipelineTaskStatusVO vo = new PipelineTaskStatusVO();
        vo.setTaskId(status.getTaskId());
        fillTaskStatus(vo, taskId);
        return ApiResponse.success("查询成功", vo);
    }

    // ── 8. 查询执行状态（旧端点，按 executionId 查 ecos_pipeline_execution） ─

    @GetMapping("/executions/{id}")
    public ApiResponse<PipelineExecutionVO> getExecution(@PathVariable String id) {
        PipelineExecution exec = repository.findExecutionById(id);
        if (exec == null) {
            throw new NotFoundException("执行记录不存在: " + id);
        }
        return ApiResponse.success("查询成功", pipelineService.toExecutionVO(exec));
    }

    // ── 9. 新增：Pipeline 执行历史（分页） ────────────────

    /**
     * GET /api/v1/pipeline/definitions/{id}/executions?page=x&pageSize=y
     * 返回 ecos_pipeline_execution 分页记录（page/pageSize/total/items）。
     */
    @GetMapping("/definitions/{id}/executions")
    public ApiResponse<PipelineExecutionPageVO> listExecutions(
            @PathVariable String id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        // 校验定义存在（NOT_FOUND 语义），ARCHIVED 视为不存在
        PipelineDefinition def = pipelineService.getDefinition(id);
        if ("ARCHIVED".equals(def.getStatus())) {
            throw new NotFoundException("Pipeline 定义已被删除: " + id);
        }
        return ApiResponse.success("查询成功", pipelineService.listExecutions(id, page, pageSize));
    }

    // ==================== 辅助 ====================

    /**
     * 从 runtime-task 状态填充 VO（status/progress/result/ errorMessage 等）。
     */
    private void fillTaskStatus(PipelineTaskStatusVO vo, String taskId) {
        try {
            TaskStatus status = taskManagementService.getTaskStatus(taskId);
            if (status != null) {
                vo.setStatus(status.getStatus() != null ? status.getStatus().name() : "UNKNOWN");
                vo.setStatusMessage(status.getStatusMessage());
                vo.setProgress(status.getProgress());
                vo.setCurrentStepId(status.getCurrentStepId());
                vo.setStartTime(status.getStartTime() != null ? status.getStartTime().getTime() : null);
                vo.setEndTime(status.getEndTime() != null ? status.getEndTime().getTime() : null);
                vo.setResult(status.getResult());
                vo.setErrorMessage(status.getErrorMessage());
            }
        } catch (ITaskManagementService.TaskManagementException e) {
            log.warn("查询 runtime-task 状态失败: taskId={}, error={}", taskId, e.getMessage());
        }
    }
}
