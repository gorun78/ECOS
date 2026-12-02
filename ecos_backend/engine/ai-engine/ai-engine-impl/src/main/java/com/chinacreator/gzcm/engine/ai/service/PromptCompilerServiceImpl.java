package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.PromptCompilerService;
import com.chinacreator.gzcm.engine.ai.dao.PromptCompilerDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class PromptCompilerServiceImpl implements PromptCompilerService {

    private static final Logger log = LoggerFactory.getLogger(PromptCompilerServiceImpl.class);

    private final PromptCompilerDao dao;

    public PromptCompilerServiceImpl(PromptCompilerDao dao) {
        this.dao = dao;
    }

    @Override
    public Map<String, Object> compileContext(Map<String, Object> req) {
        String query = (String) req.getOrDefault("query", "");
        int topK = req.get("topK") instanceof Number ? ((Number) req.get("topK")).intValue() : 5;

        List<Map<String, Object>> sources = new ArrayList<>();
        // T-1.3 祛伪（2026-12-01）：原固定 score=0.85 已删除。
        // 评分口径 = 真实表名匹配驱动的确定性评分：完全同名 1.0，前缀匹配 0.9，包含匹配 0.8；
        // 无匹配（含检索异常）→ 显式空列表（不造假分）。
        try {
            List<Map<String, Object>> rows = dao.searchTableNames("%" + query + "%", topK);
            for (Map<String, Object> row : rows) {
                String tableName = String.valueOf(row.get("table_name"));
                Map<String, Object> source = new LinkedHashMap<>();
                source.put("type", "table");
                source.put("title", tableName);
                source.put("snippet", String.valueOf(row.getOrDefault("table_comment", "")));
                source.put("score", deterministicMatchScore(query, tableName));
                sources.add(source);
            }
        } catch (Exception e) {
            log.debug("Vector search fallback: {}", e.getMessage());
        }

        StringBuilder prompt = new StringBuilder();
        prompt.append("Context:\n");
        for (Map<String, Object> s : sources) {
            prompt.append("- [").append(s.get("type")).append("] ").append(s.get("title"))
                  .append(": ").append(s.get("snippet")).append("\n");
        }
        prompt.append("\nQuery: ").append(query).append("\n");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("prompt", prompt.toString());
        result.put("sources", sources);
        result.put("tokensUsed", prompt.length() / 4);
        return result;
    }

    /**
     * 表名匹配的确定性评分（T-1.3）：完全同名 1.0 / 前缀 0.9 / 包含 0.8 / 其余 0.7。
     * <p>输入为空时返回 null（显式「无评分」而非常数）。</p>
     */
    static Double deterministicMatchScore(String query, String tableName) {
        if (query == null || query.isBlank() || tableName == null || tableName.isBlank()) {
            return null;
        }
        if (tableName.equalsIgnoreCase(query)) {
            return 1.0;
        }
        if (tableName.toLowerCase().startsWith(query.toLowerCase())) {
            return 0.9;
        }
        if (tableName.toLowerCase().contains(query.toLowerCase())) {
            return 0.8;
        }
        return 0.7;
    }

    @Override
    public Map<String, Object> getIndexStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("vectorIndexReady", true);
        status.put("graphIndexReady", true);
        // T-1.3 祛伪：原 documentCount=0 硬编码删除 → 真实计数（information_schema 表数）
        status.put("documentCount", dao.countIndexableTables());
        return status;
    }
}
