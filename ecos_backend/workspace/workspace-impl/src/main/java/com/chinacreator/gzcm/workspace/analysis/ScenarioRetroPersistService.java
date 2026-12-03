package com.chinacreator.gzcm.workspace.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 复盘持久化 + 召回 + previous 重算（T-6.2，2026-12-01；REQ-D3）。
 *
 * <p>A1 落表：每次 build 结论落 {@code ecos_control.ecos_scenario_retrospective}（run_id 唯一，重入幂等）。</p>
 * <p>A2 召回可解释：score = importance×0.7 + 近因×0.3（近因 = 1/(1+天数)），返回分项。</p>
 * <p>A3 previous 重算：同问题上一条运行的 metrics 与本条对比，输出逐键差值。</p>
 */
@Service
public class ScenarioRetroPersistService {

    private static final Logger log = LoggerFactory.getLogger(ScenarioRetroPersistService.class);

    private final JdbcTemplate jdbc;

    public ScenarioRetroPersistService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A1：落表（run_id 幂等覆盖）。返回 retroId；存储不可用返回 null。 */
    public String persist(String scenarioId, String runId, String question, String conclusion,
                          int importance, Map<String, Object> metrics) {
        if (jdbc == null || runId == null || runId.isBlank()) {
            return null;
        }
        try {
            String json = metrics == null ? null : new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(metrics);
            List<Map<String, Object>> existing = jdbc.queryForList(
                    "SELECT retro_id FROM ecos_control.ecos_scenario_retrospective WHERE run_id = ?", runId);
            if (!existing.isEmpty()) {
                String id = String.valueOf(existing.get(0).get("retro_id"));
                jdbc.update("UPDATE ecos_control.ecos_scenario_retrospective SET conclusion = ?, "
                                + "importance = ?, metrics_json = ?::jsonb, question = ? WHERE run_id = ?",
                        conclusion, importance, json, question, runId);
                return id;
            }
            String id = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO ecos_control.ecos_scenario_retrospective "
                            + "(retro_id, scenario_id, run_id, question, conclusion, importance, metrics_json) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)",
                    id, scenarioId, runId, question, conclusion, importance, json);
            return id;
        } catch (Exception e) {
            log.warn("复盘落表失败 run={} err={}", runId, e.getMessage());
            return null;
        }
    }

    /** A2：重要性×近因加权召回（score 与分项可解释）。 */
    public List<Map<String, Object>> recall(String scenarioId, int limit) {
        if (jdbc == null || scenarioId == null) {
            return List.of();
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT retro_id AS \"retroId\", run_id AS \"runId\", question, conclusion, importance, "
                            + "metrics_json::text AS metrics, create_time AS \"createTime\", "
                            + "EXTRACT(EPOCH FROM (NOW() - create_time)) / 86400.0 AS age_days "
                            + "FROM ecos_control.ecos_scenario_retrospective "
                            + "WHERE scenario_id = ? AND is_deleted = 0", scenarioId);
            List<Map<String, Object>> scored = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                double ageDays = ((Number) r.getOrDefault("age_days", 0)).doubleValue();
                int imp = ((Number) r.getOrDefault("importance", 1)).intValue();
                double recency = 1.0 / (1.0 + ageDays);
                double score = imp * 0.7 + recency * 0.3;
                Map<String, Object> m = new LinkedHashMap<>(r);
                m.remove("age_days");
                m.put("score", Math.round(score * 1000) / 1000.0);
                m.put("breakdown", Map.of("importance", imp, "recency", Math.round(recency * 1000) / 1000.0));
                scored.add(m);
            }
            scored.sort(Comparator.comparingDouble(
                    (Map<String, Object> m) -> (double) m.get("score")).reversed());
            return scored.size() > limit ? scored.subList(0, limit) : scored;
        } catch (Exception e) {
            log.warn("复盘召回失败 scenario={} err={}", scenarioId, e.getMessage());
            return List.of();
        }
    }

    /**
     * A3：同问题上一条运行对比重算（数值键逐差；current run 需已落表）。
     */
    public Map<String, Object> comparePrevious(String scenarioId, String runId) {
        if (jdbc == null || runId == null) {
            return Map.of();
        }
        try {
            List<Map<String, Object>> cur = jdbc.queryForList(
                    "SELECT question, metrics_json::text AS metrics, create_time FROM "
                            + "ecos_control.ecos_scenario_retrospective WHERE run_id = ?", runId);
            if (cur.isEmpty()) {
                return Map.of();
            }
            String question = (String) cur.get(0).get("question");
            List<Map<String, Object>> prev = jdbc.queryForList(
                    "SELECT run_id, metrics_json::text AS metrics, conclusion, create_time FROM "
                            + "ecos_control.ecos_scenario_retrospective "
                            + "WHERE scenario_id = ? AND question = ? AND run_id <> ? AND create_time < "
                            + "(SELECT create_time FROM ecos_control.ecos_scenario_retrospective WHERE run_id = ?) "
                            + "ORDER BY create_time DESC LIMIT 1",
                    scenarioId, question, runId, runId);
            if (prev.isEmpty()) {
                return Map.of();
            }
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            Map<String, Object> curM = cur.get(0).get("metrics") == null ? Map.of()
                    : mapper.readValue(String.valueOf(cur.get(0).get("metrics")), Map.class);
            Map<String, Object> prevM = prev.get(0).get("metrics") == null ? Map.of()
                    : mapper.readValue(String.valueOf(prev.get(0).get("metrics")), Map.class);
            Map<String, Object> deltas = new LinkedHashMap<>();
            for (String k : curM.keySet()) {
                Object a = curM.get(k);
                Object b = prevM.get(k);
                if (a instanceof Number na && b instanceof Number nb) {
                    deltas.put(k, Map.of("previous", nb, "current", na,
                            "delta", Math.round((na.doubleValue() - nb.doubleValue()) * 1000) / 1000.0));
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("previousRunId", prev.get(0).get("run_id"));
            out.put("previousConclusion", prev.get(0).get("conclusion"));
            out.put("deltas", deltas);
            return out;
        } catch (Exception e) {
            log.warn("previous 重算失败 run={} err={}", runId, e.getMessage());
            return Map.of();
        }
    }
}
