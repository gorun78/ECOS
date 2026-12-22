package com.chinacreator.gzcm.engine.ai.controller;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.ai.dao.AipPipelineDao;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineDO;
import com.chinacreator.gzcm.engine.ai.dto.AipDeleteResultVO;
import com.chinacreator.gzcm.engine.ai.dto.AipPipelineSummaryVO;
import com.chinacreator.gzcm.engine.ai.dto.AipPipelineUpsertRequest;
import com.chinacreator.gzcm.engine.ai.dto.AipPipelineVO;
import com.chinacreator.gzcm.engine.ai.dto.AipTemplateInstantiateRequest;
import com.chinacreator.gzcm.engine.ai.pipeline.AipGraphValidator;
import com.chinacreator.gzcm.engine.ai.pipeline.AipPipelineExecutionService;
import com.chinacreator.gzcm.engine.ai.security.ToolSubjectResolver;
import com.chinacreator.gzcm.engine.ai.template.AipPipelineTemplateService;
import com.chinacreator.gzcm.engine.ai.template.DefinitionJsonCodec;

/**
 * AIP Pipeline CRUD REST API — AI 工作台逻辑编排定义的创建、编辑、执行管理。
 *
 * <h3>端点（路径与响应键序自 DI-2 #147EC 起冻结，本批只换持久化介质）：</h3>
 * <ul>
 *   <li>GET    /api/v1/aip/pipelines          — 列出所有 Pipeline</li>
 *   <li>POST   /api/v1/aip/pipelines          — 创建 Pipeline</li>
 *   <li>GET    /api/v1/aip/pipelines/{id}     — Pipeline 详情</li>
 *   <li>PUT    /api/v1/aip/pipelines/{id}     — 更新 Pipeline</li>
 *   <li>DELETE /api/v1/aip/pipelines/{id}     — 删除 Pipeline</li>
 *   <li>POST   /api/v1/aip/pipelines/{id}/execute — 执行 Pipeline</li>
 * </ul>
 *
 * <p><b>持久化（V329）</b>：经 {@link AipPipelineDao} 落 {@code ecos_ai.ecos_aip_pipeline}
 * （原 {@code ConcurrentHashMap} 内存 store 刷新即丢 = P0 缺陷修复）；{@code definition_json}
 * 保存画布 nodes/edges/steps 完整定义。</p>
 *
 * <p>身份：tenant/operator 取自 {@link ToolSubjectResolver}（token 上下文单源，禁请求体自报；
 * 与 wagent 域 {@code WAgentIdentityResolver} 同通道）。租户缺失时以 {@code default} 兜底，
 * 保持既有单租户前端行为不变。</p>
 */
@RestController
@RequestMapping("/api/v1/aip/pipelines")
public class AIPPipelineController {

    private static final Logger log = LoggerFactory.getLogger(AIPPipelineController.class);

    private static final String DEFAULT_TENANT = "default";

    private final AipPipelineDao pipelineDao;
    private final ToolSubjectResolver subjectResolver;
    private final AipPipelineTemplateService templateService;
    private final AipPipelineExecutionService executionService;
    private final com.chinacreator.gzcm.engine.ai.pipeline.AipPipelineRunService runService;
    private final com.chinacreator.gzcm.engine.ai.service.AgentStudioService studioServiceForResume;

    public AIPPipelineController(ObjectProvider<AipPipelineDao> pipelineDaoProvider,
                                 ObjectProvider<ToolSubjectResolver> subjectResolverProvider,
                                 ObjectProvider<AipPipelineTemplateService> templateServiceProvider,
                                 ObjectProvider<AipPipelineExecutionService> executionServiceProvider,
                                 ObjectProvider<com.chinacreator.gzcm.engine.ai.pipeline.AipPipelineRunService> runServiceProvider,
                                 ObjectProvider<com.chinacreator.gzcm.engine.ai.service.AgentStudioService> studioProvider) {
        this.pipelineDao = pipelineDaoProvider.getIfAvailable();
        this.subjectResolver = subjectResolverProvider.getIfAvailable();
        this.templateService = templateServiceProvider.getIfAvailable();
        this.executionService = executionServiceProvider.getIfAvailable();
        this.runService = runServiceProvider.getIfAvailable();
        this.studioServiceForResume = studioProvider.getIfAvailable();
    }

    // ═══════════════ 列表 ═══════════════

    @GetMapping
    public ApiResponse<List<AipPipelineSummaryVO>> listPipelines() {
        List<AipPipelineSummaryVO> result = pipelineDao.findAll(currentTenant()).stream()
                .map(AIPPipelineController::toSummary)
                .collect(Collectors.toList());
        return ApiResponse.success(result);
    }

    // ═══════════════ 详情 ═══════════════

    @GetMapping("/{id}")
    public ApiResponse<AipPipelineVO> getPipeline(@PathVariable String id) {
        AipPipelineDO row = pipelineDao.findById(currentTenant(), id).orElse(null);
        if (row == null) return ApiResponse.notFound("Pipeline " + id + " 不存在");
        return ApiResponse.success(toVO(row));
    }

    // ═══════════════ 创建 ═══════════════

    @PostMapping
    public ApiResponse<AipPipelineVO> createPipeline(@RequestBody AipPipelineUpsertRequest body) {
        String name = body.name() == null ? "" : body.name().trim();
        if (name.isEmpty()) {
            return ApiResponse.badRequest("AIP-001: 'name' is required");
        }
        String id = UUID.randomUUID().toString();
        String description = body.description() == null ? "" : body.description();
        Object steps = body.steps() == null ? List.of() : body.steps();
        String definitionJson = DefinitionJsonCodec.build(body.steps(), body.nodes(), body.edges());
        // 2026-12-21 属性面板重构批：保存期节点类型/必填校验（此前零校验，延迟到执行期才失败）
        List<String> issues = AipGraphValidator.validate(definitionJson);
        if (!issues.isEmpty()) {
            return ApiResponse.badRequest(String.join("; ", issues));
        }

        AipPipelineDO row = new AipPipelineDO();
        row.setId(id);
        row.setTenantId(currentTenant());
        row.setName(name);
        row.setDescription(description);
        row.setDefinitionJson(definitionJson);
        row.setStatus("draft");
        row.setTemplateRef(body.templateRef());
        row.setVersionNo("1");
        row.setCreateBy(currentOperator());
        row.setUpdateBy(currentOperator());
        pipelineDao.insert(row);
        log.info("AIP Pipeline created: {} [{}]", id, name);
        AipPipelineDO saved = pipelineDao.findById(currentTenant(), id).orElse(row);
        return ApiResponse.success(toVO(saved));
    }

    // ═══════════════ 更新 ═══════════════

    @PutMapping("/{id}")
    public ApiResponse<AipPipelineVO> updatePipeline(
            @PathVariable String id,
            @RequestBody AipPipelineUpsertRequest body) {
        AipPipelineDO existing = pipelineDao.findById(currentTenant(), id).orElse(null);
        if (existing == null) return ApiResponse.notFound("Pipeline " + id + " 不存在");
        if (body.name() != null) existing.setName(body.name());
        if (body.description() != null) existing.setDescription(body.description());
        if (body.status() != null) existing.setStatus(body.status());
        if (body.steps() != null || body.nodes() != null || body.edges() != null) {
            String merged = DefinitionJsonCodec.merge(
                    existing.getDefinitionJson(), body.steps(), body.nodes(), body.edges());
            // 2026-12-21 属性面板重构批：保存期图校验（同 create；历史行不回溯，仅校验本次写入）
            List<String> issues = AipGraphValidator.validate(merged);
            if (!issues.isEmpty()) {
                return ApiResponse.badRequest(String.join("; ", issues));
            }
            existing.setDefinitionJson(merged);
        }
        existing.setUpdateBy(currentOperator());
        pipelineDao.update(existing);
        log.info("AIP Pipeline updated: {}", id);
        return ApiResponse.success(toVO(pipelineDao.findById(currentTenant(), id).orElse(existing)));
    }

    // ═══════════════ 删除 ═══════════════

    @DeleteMapping("/{id}")
    public ApiResponse<AipDeleteResultVO> deletePipeline(@PathVariable String id) {
        int affected = pipelineDao.softDelete(currentTenant(), id, currentOperator());
        if (affected > 0) {
            log.info("AIP Pipeline deleted: {}", id);
            return ApiResponse.success(new AipDeleteResultVO(true, id));
        }
        return ApiResponse.notFound("Pipeline " + id + " 不存在");
    }

    // ═══════════════ 执行 ═══════════════

    /**
     * 执行编排（2026-11-23 语义修正；2026-12-04 P0-01 收敛为「持久化运行事实源」）。
     *
     * <p><b>P0-01 改造</b>：run 记录落 {@code ecos_ai.ecos_aip_pipeline_run*}} 三表，
     * 回执保留既有 4 键（pipelineId/status/message/executedAt）并追加 runId/nodeTraces/outputs。
     * 支持 {@code inputs.idempotencyKey} 幂等键：同键重放返回既有 run 不重复执行。</p>
     */
    @PostMapping("/{id}/execute")
    public ApiResponse<Map<String, Object>> executePipeline(@PathVariable String id,
                                                            @RequestBody(required = false) Map<String, Object> inputs) {
        AipPipelineDO existing = pipelineDao.findById(currentTenant(), id).orElse(null);
        if (existing == null) return ApiResponse.notFound("Pipeline " + id + " 不存在");
        Map<String, Object> body = inputs == null ? Map.of() : inputs;
        Object idemRaw = body.get("idempotencyKey");
        String idempotencyKey = idemRaw == null ? null : String.valueOf(idemRaw);
        Map<String, Object> runInputs = new LinkedHashMap<>(body);
        runInputs.remove("idempotencyKey");
        runInputs.remove("timeoutMillis");
        long timeout = body.get("timeoutMillis") instanceof Number n
                ? n.longValue() : AipPipelineExecutionService.DEFAULT_TIMEOUT_MS;

        if (runService != null && runService.hasDao()) {
            Map<String, Object> view = runService.executeSync(currentTenant(), currentOperator(),
                    id, runInputs, idempotencyKey, timeout);
            String status = String.valueOf(view.get("status"));
            String rowStatus = "SUCCEEDED".equals(status) ? "completed" : "failed";
            pipelineDao.markExecuted(currentTenant(), id, rowStatus, currentOperator());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("pipelineId", id);
            data.put("status", "SUCCEEDED".equals(status) ? "executed" : "failed");
            data.put("message", view.getOrDefault("message", view.get("errorMessage")));
            data.put("executedAt", Instant.now().toString());
            data.putAll(view); // runId/executionId/nodeTraces/definitionHash/...
            return ApiResponse.success(data);
        }
        if (executionService == null) {
            return ApiResponse.error(503, "AIP-EXEC-503: 编排执行器未装配");
        }
        AipPipelineExecutionService.Result result =
                executionService.execute(currentTenant(), id, runInputs, timeout);
        String rowStatus = result.degraded() ? "failed" : "completed";
        pipelineDao.markExecuted(currentTenant(), id, rowStatus, currentOperator());
        log.info("AIP Pipeline executed: {} status={} degraded={}", id, result.status(), result.degraded());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pipelineId", id);
        data.put("status", "completed".equals(result.status()) ? "executed" : "failed");
        data.put("message", result.message());
        data.put("executedAt", Instant.now().toString());
        data.put("executionId", result.executionId());
        data.put("degraded", result.degraded());
        data.put("executedNodes", result.executedNodes());
        data.put("nodeOrder", result.nodeOrder());
        data.put("nodeTraces", result.nodeTraces());
        data.put("outputs", result.outputs());
        // T-2.6：挂起时携带审批快照，调用方据此走 resume 端点
        data.put("approval", result.approval());
        return ApiResponse.success(data);
    }

    /**
     * T-2.6（2026-12-01）：审批回调恢复 — POST /api/v1/aip/pipelines/executions/{executionId}/resume。
     *
     * <p>body: {@code {decision: "APPROVED"|"REJECTED"}}。运行必须处于 PENDING_APPROVAL，
     * 否则 409（防重复回调）。同意 ⇒ 继续图执行；拒绝 ⇒ 终态 REJECTED，下游 skipped。</p>
     */
    @PostMapping("/executions/{executionId}/resume")
    public ApiResponse<Map<String, Object>> resumeExecution(@PathVariable String executionId,
                                                            @RequestBody Map<String, Object> body) {
        String decision = body == null || body.get("decision") == null
                ? null : String.valueOf(body.get("decision"));
        // P0-01：持久化运行优先（重启后可恢复）；旧内存路径仅做未持久化运行的适配
        if (runService != null && runService.hasDao()) {
            Map<String, Object> view = runService.resume(currentTenant(), currentOperator(), executionId, decision);
            if (view != null) {
                Map<String, Object> data = new LinkedHashMap<>(view);
                data.put("executionId", executionId);
                return ApiResponse.success(data);
            }
        }
        var after = studioResumeService() == null ? null
                : studioResumeService().resumePipeline(executionId, decision);
        if (after == null) {
            return ApiResponse.error(409, "AIP-RESUME-409: 运行不存在、未处于 PENDING_APPROVAL 或 decision 非法");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("executionId", executionId);
        data.put("status", after.getStatus());
        data.put("message", after.getResult() == null ? null : after.getResult().get("message"));
        Map<String, Object> traces = new LinkedHashMap<>();
        after.getNodeTraces().forEach((nodeId, t) -> {
            Map<String, Object> tm = new LinkedHashMap<>();
            tm.put("status", t.getStatus());
            tm.put("latencyMs", t.getLatencyMs());
            if (t.getErrorMessage() != null) tm.put("error", t.getErrorMessage());
            traces.put(nodeId, tm);
        });
        data.put("nodeTraces", traces);
        return ApiResponse.success(data);
    }

    // ═══════════════ P0-01 运行事实源端点 ═══════════════

    /**
     * 异步启动一次运行 — POST /api/v1/aip/pipelines/{id}/runs。
     *
     * <p>提交即返回 runId（不占 HTTP 线程）；body 支持 {@code idempotencyKey}/{@code timeoutMillis}
     * 与任意节点入参。幂等命中返回既有 run（不重复执行副作用）。</p>
     */
    @PostMapping("/{id}/runs")
    public ApiResponse<Map<String, Object>> startRun(@PathVariable String id,
                                                     @RequestBody(required = false) Map<String, Object> body) {
        if (pipelineDao.findById(currentTenant(), id).isEmpty()) {
            return ApiResponse.notFound("Pipeline " + id + " 不存在");
        }
        if (runService == null || !runService.hasDao()) {
            return ApiResponse.error(503, "AIP-RUN-503: 运行事实源未装配（V389 未迁移或 DAO 不可用）");
        }
        Map<String, Object> b = body == null ? Map.of() : body;
        String idempotencyKey = b.get("idempotencyKey") == null ? null : String.valueOf(b.get("idempotencyKey"));
        long timeout = b.get("timeoutMillis") instanceof Number n
                ? n.longValue() : com.chinacreator.gzcm.engine.ai.pipeline.AipPipelineRunService.DEFAULT_RUN_TIMEOUT_MS;
        Map<String, Object> inputs = new LinkedHashMap<>(b);
        inputs.remove("idempotencyKey");
        inputs.remove("timeoutMillis");
        var run = runService.startRun(currentTenant(), currentOperator(), id, inputs, idempotencyKey, timeout);
        return ApiResponse.success(runService.toView(run));
    }

    /** 运行详情 — GET /api/v1/aip/pipelines/runs/{runId}（重启后从 DB 还原）。 */
    @GetMapping("/runs/{runId}")
    public ApiResponse<Map<String, Object>> getRun(@PathVariable String runId) {
        if (runService == null || !runService.hasDao()) {
            return ApiResponse.error(503, "AIP-RUN-503: 运行事实源未装配");
        }
        return runService.getRun(currentTenant(), runId)
                .map(ApiResponse::success)
                .orElseGet(() -> ApiResponse.notFound("Run " + runId + " 不存在"));
    }

    /** 运行列表 — GET /api/v1/aip/pipelines/run-list?pipelineId=&status=&limit=&offset=
     *  （单段字面量 {@code /runs} 会被 {@code /{id}} 通配先吃掉，实测同 template-sources 注释，故用复合段）。 */
    @GetMapping("/run-list")
    public ApiResponse<List<Map<String, Object>>> listRuns(@org.springframework.web.bind.annotation.RequestParam(required = false) String pipelineId,
                                                           @org.springframework.web.bind.annotation.RequestParam(required = false) String status,
                                                           @org.springframework.web.bind.annotation.RequestParam(defaultValue = "50") int limit,
                                                           @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int offset) {
        if (runService == null || !runService.hasDao()) {
            return ApiResponse.success(List.of());
        }
        return ApiResponse.success(runService.listRuns(currentTenant(), pipelineId, status, limit, offset));
    }

    /** 请求取消 — POST /api/v1/aip/pipelines/runs/{runId}/cancel（终态不可取消 ⇒ 409）。 */
    @PostMapping("/runs/{runId}/cancel")
    public ApiResponse<Map<String, Object>> cancelRun(@PathVariable String runId) {
        if (runService == null || !runService.hasDao()) {
            return ApiResponse.error(503, "AIP-RUN-503: 运行事实源未装配");
        }
        Map<String, Object> view = runService.cancel(currentTenant(), currentOperator(), runId);
        if (view == null) {
            return ApiResponse.error(409, "AIP-CANCEL-409: 运行不存在或已终态（终态不可取消）");
        }
        return ApiResponse.success(view);
    }

    /** resume 走同一 AgentStudioService 实例（executionService 内部持有）；独立取不到时返回 null。 */
    private com.chinacreator.gzcm.engine.ai.service.AgentStudioService studioResumeService() {
        return studioServiceForResume;
    }

    // ═══════════════ 模板（Wagent Playbook → 逻辑流骨架，批 2） ═══════════════

    /**
     * 模板目录 — GET /api/v1/aip/pipelines/template-sources。
     *
     * <p>段名刻意不用单数 {@code /templates} 之外的歧义形态：{@code /{id}} 通配会先吃到
     * 字面段（实测 404「Pipeline templates 不存在」），故用复合段避开与 {@code /{id}} 竞争。</p>
     * 空目录是合法结果（本租户无 Playbook 引用 / 内容源未装配），不报错。
     */
    @GetMapping("/template-sources")
    public ApiResponse<List<AipPipelineTemplateService.TemplateItem>> listTemplates() {
        if (templateService == null) {
            return ApiResponse.success(List.of());
        }
        return ApiResponse.success(templateService.listTemplates(currentTenant()));
    }

    /**
     * 模板实例化 — POST /api/v1/aip/pipelines/template-sources/instantiate。
     *
     * <p><b>ref 走请求体而非路径段</b>：模板引用天然含 {@code /}（git ref
     * {@code repo/pb1}、内置 {@code builtin/intent/FORECAST}），编码成 {@code %2F} 会被
     * Tomcat 以 400 拒绝（实测：{@code HTTP Status 400 – Bad Request}）。路径保持固定字面段，
     * 同时避开 {@code /{id}} 通配竞争。</p>
     */
    @PostMapping("/template-sources/instantiate")
    public ApiResponse<AipTemplateInstantiateRequest.Result> instantiateTemplate(
            @RequestBody(required = false) AipTemplateInstantiateRequest body) {
        if (templateService == null) {
            return ApiResponse.error(503, "AIP-T01: 模板服务未装配");
        }
        if (body == null || body.ref() == null || body.ref().isBlank()) {
            return ApiResponse.error(400, "AIP-T02: 缺少模板引用 ref");
        }
        String ref = body.ref().trim();
        String name = body.name() == null ? null : body.name().trim();
        // 失败一律上浮（AiErrorAdvice 渲染），控制器禁自 catch + 禁回显异常原文（F06-15 / X-49）
        AipPipelineTemplateService.InstantiateResult result = templateService.instantiate(
                currentTenant(), currentOperator(), ref, name,
                body.slots() == null ? Map.of() : body.slots());
        return ApiResponse.success(new AipTemplateInstantiateRequest.Result(
                result.pipelineId(),
                new AipTemplateInstantiateRequest.Report(result.mapped(), result.unmapped())));
    }

    // ═══════════════ 转换 ═══════════════

    private static AipPipelineSummaryVO toSummary(AipPipelineDO row) {
        return new AipPipelineSummaryVO(row.getId(), row.getName(), row.getDescription(), row.getStatus(),
                toInstantText(row.getCreateTime()), toInstantText(row.getUpdateTime()),
                row.getTemplateRef());
    }

    private static AipPipelineVO toVO(AipPipelineDO row) {
        Object steps = DefinitionJsonCodec.stepsOf(row.getDefinitionJson());
        String lastExecutedAt = row.getLastExecutedAt() == null
                ? null : toInstantText(row.getLastExecutedAt());
        return new AipPipelineVO(row.getId(), row.getName(), row.getDescription(), steps, row.getStatus(),
                toInstantText(row.getCreateTime()), toInstantText(row.getUpdateTime()), lastExecutedAt,
                row.getTemplateRef());
    }

    private static String toInstantText(LocalDateTime time) {
        return time == null ? Instant.now().toString() : time.toInstant(ZoneOffset.UTC).toString();
    }

    private String currentTenant() {
        String tenantId = subjectTenant();
        return tenantId == null ? DEFAULT_TENANT : tenantId;
    }

    private String currentOperator() {
        String userId = subjectUserId();
        return userId == null ? "system" : userId;
    }

    private String subjectTenant() {
        if (subjectResolver == null) return null;
        var subject = subjectResolver.resolve();
        if (subject == null || subject.tenantId() == null || subject.tenantId().isBlank()) return null;
        return subject.tenantId().trim();
    }

    private String subjectUserId() {
        if (subjectResolver == null) return null;
        var subject = subjectResolver.resolve();
        if (subject == null || subject.userId() == null || subject.userId().isBlank()) return null;
        return subject.userId().trim();
    }
}
