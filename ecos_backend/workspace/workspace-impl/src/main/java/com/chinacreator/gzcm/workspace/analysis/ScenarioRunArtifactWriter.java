package com.chinacreator.gzcm.workspace.analysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.chinacreator.gzcm.common.service.IObjectStorageService;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 场景运行产物写通道（V367 批次 F；T-3.5 补重试与告警 2026-12-01）。
 *
 * <p>实体字节落对象存储（MinIO / PG 实现二选一，由既有 {@link IObjectStorageService} 决定），
 * DB 只存 {@code storage_ref/digest/size_bytes}。存储不可用时<b>不写引用行</b> ——
 * 不产生「有引用无实体」的假产物。</p>
 *
 * <p>T-3.5（REQ-B2 归档失败可重试且告警可见）：</p>
 * <ul>
 *   <li>写失败 ⇒ 进程内重试队列，最多 {@value #MAX_ATTEMPTS} 次，指数退避（1s/2s/4s）；</li>
 *   <li>重试耗尽 ⇒ 记入告警表（内存，按 run 可查），{@code /scenario-runs/{runId}/artifact-alerts} 可见；</li>
 *   <li>告警条数上限 {@value #MAX_ALERTS}（防泄漏）；</li>
 *   <li>重试与告警都<b>不打断运行主链路</b>（运行结果照常返回，归档问题可观测可重试）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
@Component
public class ScenarioRunArtifactWriter {

    private static final Logger log = LoggerFactory.getLogger(ScenarioRunArtifactWriter.class);

    /** 单产物最大尝试次数（含首次）。 */
    static final int MAX_ATTEMPTS = 3;
    /** 告警表容量上限。 */
    static final int MAX_ALERTS = 200;
    /** 重试退避基数（毫秒）；测试用 setter 调小。 */
    private long retryBackoffMs = 1000L;

    private final WorkspaceDataDao dao;
    private final ObjectProvider<IObjectStorageService> storageProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** runId → 告警列表（重试耗尽的可观测痕迹；运行主链路不因之失败）。 */
    private final Map<String, CopyOnWriteArrayList<Map<String, Object>>> alertsByRun = new ConcurrentHashMap<>();

    public ScenarioRunArtifactWriter(WorkspaceDataDao dao,
                                     ObjectProvider<IObjectStorageService> storageProvider) {
        this.dao = dao;
        this.storageProvider = storageProvider;
    }

    /** 测试钩子：把退避基数调小（生产禁用/无需暴露）。 */
    void setRetryBackoffMsForTest(long ms) {
        this.retryBackoffMs = ms;
    }

    /** 写一段 JSON 产物；失败进入重试，最终失败留告警，不打断运行主链路。 */
    public void writeJson(String runId, String scenarioId, String artifactType, Object payload) {
        if (payload == null) return;
        IObjectStorageService storage = storageProvider.getIfAvailable();
        if (storage == null) {
            log.warn("场景产物：对象存储未装配，跳过 {} run={}", artifactType, runId);
            return;
        }
        String lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                byte[] bytes = objectMapper.writeValueAsBytes(payload);
                String key = "scenario-runs/" + scenarioId + "/" + runId + "/"
                        + artifactType.toLowerCase() + "-" + UUID.randomUUID() + ".json";
                storage.putObject(key, bytes, "application/json");
                // 主键列 VARCHAR(36)：直接用 UUID（带 art- 前缀会 40 字符撞长度）
                dao.insertRunArtifact(UUID.randomUUID().toString(), runId, scenarioId,
                        artifactType, key, sha256Hex(bytes), bytes.length);
                if (attempt > 1) {
                    log.info("场景产物重试成功 type={} run={} attempt={}", artifactType, runId, attempt);
                }
                return;
            } catch (Exception e) {
                lastError = e.getMessage();
                log.warn("场景产物写入失败 type={} run={} attempt={}/{} err={}",
                        artifactType, runId, attempt, MAX_ATTEMPTS, lastError);
                if (attempt < MAX_ATTEMPTS) {
                    sleepQuietly(retryBackoffMs * (1L << (attempt - 1)));
                }
            }
        }
        // 重试耗尽 ⇒ 告警（可查），运行主链路不受影响
        raiseAlert(runId, scenarioId, artifactType, lastError);
    }

    /** 某 run 的归档告警快照（运行详情/运维面可查；空列表表示无告警）。 */
    public List<Map<String, Object>> alertsOf(String runId) {
        List<Map<String, Object>> list = alertsByRun.get(runId);
        return list == null ? List.of() : List.copyOf(list);
    }

    /** 全部告警（运维面；按告警顺序）。 */
    public List<Map<String, Object>> allAlerts() {
        List<Map<String, Object>> out = new ArrayList<>();
        alertsByRun.values().forEach(out::addAll);
        return out;
    }

    private void raiseAlert(String runId, String scenarioId, String artifactType, String error) {
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("runId", runId);
        alert.put("scenarioId", scenarioId);
        alert.put("artifactType", artifactType);
        alert.put("attempts", MAX_ATTEMPTS);
        alert.put("error", error == null ? "unknown" : error);
        alert.put("timestamp", System.currentTimeMillis());
        CopyOnWriteArrayList<Map<String, Object>> list =
                alertsByRun.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>());
        while (list.size() >= MAX_ALERTS) {
            list.remove(0);
        }
        list.add(alert);
        // 恒发 warn（日志是对运维的第二通道，与告警表同源同息）
        log.warn("场景产物归档告警（重试耗尽） run={} type={} err={}", runId, artifactType, error);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(bytes);
            StringBuilder sb = new StringBuilder("sha256:");
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "sha256:unavailable";
        }
    }

    /** 供测试/调用方读取 UTF-8 字节（避免重复实现）。 */
    static byte[] utf8(String s) {
        return s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
    }
}
