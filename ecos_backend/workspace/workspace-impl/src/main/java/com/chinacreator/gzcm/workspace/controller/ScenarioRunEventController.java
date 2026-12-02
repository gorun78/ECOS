package com.chinacreator.gzcm.workspace.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.analysis.ScenarioRunArtifactWriter;
import com.chinacreator.gzcm.workspace.analysis.ScenarioRunEventStream;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 场景运行事件流端点（T-3.1，2026-12-01；REQ-B12）。
 *
 * <p>{@code GET /api/v1/workspace/question-runs/{runId}/events} — SSE 订阅：
 * 支持 {@code Last-Event-ID} 头与 {@code lastEventId} 查询参数断线续传
 * （服务端先回放 seq &gt; lastEventId 的历史，再接实时推送）。</p>
 *
 * <p>与 {@link ScenarioQuestionRunController} 分离的理由：原控制器构造器被既有测试以
 * 两参形式直构（不依赖 Spring 容器），新增依赖会破坏该测试；SSE 是独立关注点，
 * 单独成类还便于把连接管理（超时/清理）收在事件流组件一处。</p>
 *
 * @license Apache-2.0
 */
@org.springframework.web.bind.annotation.RestController
@RequestMapping("/api/v1/workspace")
public class ScenarioRunEventController {

    private final ScenarioRunEventStream eventStream;
    private final ScenarioRunArtifactWriter artifactWriter;

    public ScenarioRunEventController(ScenarioRunEventStream eventStream,
                                      ScenarioRunArtifactWriter artifactWriter) {
        this.eventStream = eventStream;
        this.artifactWriter = artifactWriter;
    }

    /**
     * T-3.5（2026-12-01）：归档告警查询 — GET /question-runs/{runId}/artifact-alerts。
     * 返回该 run 的归档重试耗尽告警（空列表=无告警）。运维面亦可用 {'*'} runId 语义？
     * 不：runId 必填（避免跨租户枚举），全量告警仅经运维通道。
     */
    @GetMapping("/question-runs/{runId}/artifact-alerts")
    public ApiResponse<java.util.List<java.util.Map<String, Object>>> artifactAlerts(@PathVariable String runId) {
        return ApiResponse.success(artifactWriter.alertsOf(runId));
    }

    /** SSE 订阅（断线可按 Last-Event-ID 续传）。 */
    @GetMapping(value = "/question-runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
            @PathVariable String runId,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Last-Event-ID", required = false)
            String lastEventIdHeader,
            @RequestParam(value = "lastEventId", required = false) Long lastEventIdParam) {
        Long last = lastEventIdParam;
        if (last == null && lastEventIdHeader != null && !lastEventIdHeader.isBlank()) {
            try {
                last = Long.parseLong(lastEventIdHeader.trim());
            } catch (NumberFormatException ignored) {
                // 非法断点值按从头续传
            }
        }
        return eventStream.subscribe(runId, last, 5 * 60 * 1000L);
    }
}
