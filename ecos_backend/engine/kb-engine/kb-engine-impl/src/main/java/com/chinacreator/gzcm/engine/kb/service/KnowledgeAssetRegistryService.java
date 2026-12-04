package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.engine.kb.dao.KnowledgeAssetRegistryDao;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * TASK-004/012 — 统一知识资产注册服务（{@code ecos_knowledge.ecos_knowledge_asset}，
 * DDL V385 此前零 Java 引用，本批接线）。
 *
 * <p>设计口径（与 DDL 注释一致）：注册表<b>只存公共属性</b>（类型/名称/域/来源/版本/
 * 生命周期/质量/发布），专业内容留在各自业务表；来源通过 {@code source_type + source_id}
 * 指向业务行。资产间血缘落 {@code ecos_knowledge_asset_relation}。</p>
 *
 * <p>数据访问全部经 {@link KnowledgeAssetRegistryDao}（DataAccessArchTest：Service 禁依赖
 * JdbcTemplate）。所有写操作真实落库，无内存兜底；非法入参显式 400。</p>
 */
@Service
public class KnowledgeAssetRegistryService {

    private static final Set<String> ASSET_TYPES = Set.of(
            "ARTICLE", "RULE", "DOCUMENT", "GRAPH_NODE", "EMBEDDING", "DATASET", "MODEL", "TERM");

    private static final Set<String> RELATION_TYPES = Set.of(
            "DERIVED_FROM", "REFERENCES", "DEPENDS_ON");

    private final KnowledgeAssetRegistryDao registryDao;

    public KnowledgeAssetRegistryService(KnowledgeAssetRegistryDao registryDao) {
        this.registryDao = registryDao;
    }

    /** 注册资产（幂等：同 source_type+source_id 已存在则返回既有资产）。 */
    public Map<String, Object> register(String assetType, String assetName, String domain,
                                        String sourceType, String sourceId, String ownerId) {
        String type = normUpper(assetType);
        if (!ASSET_TYPES.contains(type)) {
            throw new ValidationException("assetType 非法（合法值: " + ASSET_TYPES + "）");
        }
        if (assetName == null || assetName.isBlank()) {
            throw new ValidationException("assetName 不能为空");
        }
        String dom = domain == null || domain.isBlank() ? "default" : domain.trim();
        String st = blankToNull(sourceType);
        String sid = blankToNull(sourceId);

        if (st != null && sid != null) {
            List<Map<String, Object>> existing = registryDao.findAssetBySource(st, sid);
            if (!existing.isEmpty()) {
                return existing.get(0);
            }
        }
        String assetId = "ka-" + UUID.randomUUID().toString().substring(0, 12);
        registryDao.insertAsset(assetId, type, assetName.trim(), dom, st, sid, blankToNull(ownerId));
        return get(assetId);
    }

    public Map<String, Object> get(String assetId) {
        List<Map<String, Object>> rows = registryDao.findAssetById(assetId);
        if (rows.isEmpty()) {
            throw new ValidationException("ONT-001: 资产不存在: " + assetId);
        }
        return rows.get(0);
    }

    public List<Map<String, Object>> list(String assetType, String domain, int pageNum, int pageSize) {
        int size = Math.min(Math.max(pageSize, 1), 100);
        int offset = (Math.max(pageNum, 1) - 1) * size;
        return registryDao.listAssets(
                assetType == null || assetType.isBlank() ? null : normUpper(assetType),
                domain == null || domain.isBlank() ? null : domain.trim(),
                size, offset);
    }

    /** TASK-012：登记资产血缘（幂等：唯一键冲突即视为已存在）。 */
    public Map<String, Object> link(String upstreamId, String downstreamId, String relationType) {        String up = blankToNull(upstreamId);
        String down = blankToNull(downstreamId);
        String rel = normUpper(relationType);
        if (up == null || down == null) {
            throw new ValidationException("upstreamId / downstreamId 不能为空");
        }
        if (up.equals(down)) {
            throw new ValidationException("ONT-406: 资产不能依赖自身");
        }
        if (!RELATION_TYPES.contains(rel)) {
            throw new ValidationException("relationType 非法（合法值: " + RELATION_TYPES + "）");
        }
        get(up);    // 两端必须已注册（显式 400，不落悬空血缘）
        get(down);
        registryDao.insertRelation("kar-" + UUID.randomUUID().toString().substring(0, 12), up, down, rel);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("upstreamId", up);
        out.put("downstreamId", down);
        out.put("relationType", rel);
        return out;
    }

    /**
     * TASK-010 验收②：按来源反查派生资产（文档 → 派生图谱/规则/认知资产的登记面）。
     *
     * <p>来源键 = (source_type, source_id)（如 DOCUMENT + docId）；空表如实返回空列表，
     * 不伪造派生关系。sourceType 上层归一为大写字面，sourceId 不裁剪语义。</p>
     */
    public List<Map<String, Object>> listBySource(String sourceType, String sourceId) {
        String st = blankToNull(sourceType);
        String sid = blankToNull(sourceId);
        if (st == null || sid == null) {
            throw new ValidationException("sourceType / sourceId 不能为空");
        }
        return registryDao.findAssetBySource(st.trim().toUpperCase(), sid);
    }

    /** TASK-012：影响分析（多跳 BFS，上/下游分列）。 */
    public Map<String, Object> impact(String assetId, int maxDepth) {
        get(assetId);
        int depth = Math.min(Math.max(maxDepth, 1), 8);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", assetId);
        out.put("maxDepth", depth);
        out.put("upstream", bfs(assetId, depth, true));
        out.put("downstream", bfs(assetId, depth, false));
        return out;
    }

    /** TASK-005：资产生命周期（事件流 + 历史版本，资产必须存在）。 */
    public Map<String, Object> lifecycle(String assetId, int limit) {
        get(assetId);
        int safe = Math.min(Math.max(limit, 1), 200);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", assetId);
        out.put("events", registryDao.findAssetEvents(assetId, safe));
        out.put("versions", registryDao.findAssetVersions(assetId, safe));
        return out;
    }

    private List<Map<String, Object>> bfs(String assetId, int maxDepth, boolean upstream) {
        LinkedHashMap<String, Map<String, Object>> visited = new LinkedHashMap<>();
        ArrayDeque<Map.Entry<String, Integer>> queue = new ArrayDeque<>();
        queue.add(Map.entry(assetId, 0));
        while (!queue.isEmpty()) {
            Map.Entry<String, Integer> cur = queue.poll();
            if (cur.getValue() >= maxDepth) {
                continue;
            }
            for (Map<String, Object> r : registryDao.findNeighbors(cur.getKey(), upstream)) {
                String next = String.valueOf(r.get("next_id"));
                if (next.equals(assetId) || visited.containsKey(next)) {
                    continue;
                }
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("assetId", next);
                node.put("relationType", r.get("relation_type"));
                node.put("depth", cur.getValue() + 1);
                visited.put(next, node);
                queue.add(Map.entry(next, cur.getValue() + 1));
            }
        }
        return new ArrayList<>(visited.values());
    }

    private static String normUpper(String v) {
        return v == null ? "" : v.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
