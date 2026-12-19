package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.common.security.caller.CallerCredentialSource;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V394（知识工作台重组 §3.4）：场景运行成功自动生成认知资产草稿。
 *
 * <p>开关 {@code sys_config} 键 {@code kb.cognitive.autodraft.enabled}（config_group=knowledge，
 * V394 播种默认 false）。开启时在运行收尾处异步：cognitive {@code POST /assets/from-run}
 * （幂等键 sourceRunId+resultType）→ kb registry {@code POST /knowledge/registry/assets}
 * （source_type=COGNITIVE_ASSET）。失败只 warn 留痕，不阻塞运行主流程（异步线程内已脱离事务）。</p>
 */
@Service
public class CognitiveAutoDraftService {

    private static final Logger log = LoggerFactory.getLogger(CognitiveAutoDraftService.class);

    static final String SWITCH_KEY = "kb.cognitive.autodraft.enabled";
    private static final String CONFIG_GROUP = "knowledge";

    private final WorkspaceDataDao dao;
    private final TaskExecutor taskExecutor;
    private final RestTemplate cognitiveRest;
    private final RestTemplate kbRest;
    private volatile Boolean switchCached;

    public CognitiveAutoDraftService(WorkspaceDataDao dao,
                                     @Qualifier("workspaceTaskExecutor") TaskExecutor taskExecutor,
                                     @Qualifier("workspaceCognitiveInvokeRest") RestTemplate cognitiveRest,
                                     @Qualifier("workspaceDcchengRest") RestTemplate kbRest) {
        this.dao = dao;
        this.taskExecutor = taskExecutor;
        this.cognitiveRest = cognitiveRest;
        this.kbRest = kbRest;
    }

    /** 开关读取（sys_config 单源；读失败按关闭处理并留痕）。 */
    boolean enabled() {
        Boolean cached = switchCached;
        if (cached != null) {
            return cached;
        }
        boolean on = false;
        try {
            List<Map<String, Object>> rows = dao.listSysConfigByGroup(CONFIG_GROUP);
            for (Map<String, Object> row : rows) {
                if (SWITCH_KEY.equals(String.valueOf(row.get("config_key")))) {
                    on = "true".equalsIgnoreCase(String.valueOf(row.get("config_value")));
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.warn("自动草稿开关读取失败（按关闭处理）: {}", e.getMessage());
        }
        switchCached = on;
        return on;
    }

    /**
     * 运行成功后异步沉淀。调用方在事务内调用亦安全：异步体只做 REST 调用，
     * 不读写本服务事务中的数据。
     */
    public void maybeDraftFromRun(String runId, String scenarioId, String resultType, String title) {
        if (runId == null || runId.isBlank() || title == null || title.isBlank()) {
            return;
        }
        if (!enabled()) {
            return;
        }
        try {
            taskExecutor.execute(() -> draftQuietly(runId, scenarioId, resultType, title));
        } catch (RuntimeException e) {
            log.warn("自动草稿提交失败（不阻断运行）: run={} err={}", runId, e.getMessage());
        }
    }

    void draftQuietly(String runId, String scenarioId, String resultType, String title) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("runId", runId);
            body.put("scenarioId", scenarioId);
            body.put("resultType", resultType);
            body.put("title", title);
            Map<?, ?> resp = post(cognitiveRest, "/cognitive/assets/from-run", body);
            Object data = resp == null ? null : resp.get("data");
            if (!(data instanceof Map<?, ?> d)) {
                log.warn("自动草稿：from-run 应答无 data（不登记） run={}", runId);
                return;
            }
            Object assetId = d.get("assetId");
            boolean idempotent = Boolean.TRUE.equals(d.get("idempotent"));
            if (assetId == null || String.valueOf(assetId).isBlank()) {
                log.info("自动草稿：幂等命中或未产出资产 run={} idempotent={}", runId, idempotent);
                return;
            }
            Map<String, Object> reg = new LinkedHashMap<>();
            reg.put("assetType", "COGNITIVE");
            reg.put("assetName", title);
            reg.put("domain", "default");
            reg.put("sourceType", "COGNITIVE_ASSET");
            reg.put("sourceId", String.valueOf(assetId));
            post(kbRest, "/knowledge/registry/assets", reg);
            log.info("自动草稿完成 run={} assetId={} type={}", runId, assetId, resultType);
        } catch (RuntimeException e) {
            log.warn("自动草稿失败（不阻断运行）: run={} err={}", runId, e.getMessage());
        }
    }

    private Map<?, ?> post(RestTemplate rest, String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        CallerCredentialSource.applyTo(headers);
        ResponseEntity<Map> resp = rest.postForEntity(path, new HttpEntity<>(body, headers), Map.class);
        return resp.getBody();
    }
}
