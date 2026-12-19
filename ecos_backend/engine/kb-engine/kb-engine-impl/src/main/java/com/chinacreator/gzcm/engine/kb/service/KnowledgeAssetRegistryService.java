package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.engine.kb.dao.KnowledgeAssetRegistryDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(KnowledgeAssetRegistryService.class);

    private static final Set<String> ASSET_TYPES = Set.of(
            "ARTICLE", "RULE", "DOCUMENT", "GRAPH_NODE", "EMBEDDING", "DATASET", "MODEL", "TERM",
            // V394：认知域资产（Belief/Hypothesis/Model/DecisionBasis）挂接注册表；
            // 正文仍在认知域表，注册表只存公共属性（C/K 互斥：此处仅登记元数据，不搬正文）
            "COGNITIVE");

    private static final Set<String> LIFECYCLE_STATUSES = Set.of(
            "DRAFT", "UNDER_REVIEW", "VERIFIED", "PUBLISHED", "DEPRECATED", "ARCHIVED");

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

    // ── V394：写入腿（_version / _event 此前有表无写入路径） ──

    /**
     * 记录一条资产版本快照（版本号 +1，旧版本保留不可覆盖）。
     * @return 新版本号
     */
    public Map<String, Object> recordVersion(String assetId, String snapshot, String changeNote,
                                             String operatorId) {
        String id = blankToNull(assetId);
        if (id == null) {
            throw new ValidationException("assetId 不能为空");
        }
        get(id);
        int current = registryDao.currentVersion(id);
        int next = current + 1;
        registryDao.insertVersionAndBump(id, next, snapshot, blankToNull(changeNote), blankToNull(operatorId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", id);
        out.put("previousVersion", current);
        out.put("currentVersion", next);
        return out;
    }

    /**
     * 生命周期迁移（写 _event 留痕 + 更新资产行状态）。
     */
    public Map<String, Object> transition(String assetId, String toStatus, String reason,
                                          String operatorId) {
        String id = blankToNull(assetId);
        if (id == null) {
            throw new ValidationException("assetId 不能为空");
        }
        String to = normUpper(toStatus);
        if (!LIFECYCLE_STATUSES.contains(to)) {
            throw new ValidationException("toStatus 非法（合法值: " + LIFECYCLE_STATUSES + "）");
        }
        Map<String, Object> asset = get(id);
        String from = asset.get("lifecycle_status") == null ? null
                : String.valueOf(asset.get("lifecycle_status")).toUpperCase(Locale.ROOT);
        int version = registryDao.currentVersion(id);
        registryDao.updateLifecycle(id, to);
        registryDao.insertEvent("kae-" + UUID.randomUUID().toString().substring(0, 12), id,
                String.valueOf(asset.get("asset_type")), "LIFECYCLE_TRANSITION",
                from, to, blankToNull(operatorId), blankToNull(reason), Math.max(version, 1));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", id);
        out.put("fromStatus", from);
        out.put("toStatus", to);
        return out;
    }

    /**
     * 自动登记钩子（幂等；失败只 warn 不抛出 —— 登记是追溯增强，绝不允许反向中断主业务）。
     * 调用方：文档 ingest 完成、规则创建、文章创建、认知资产沉淀。
     */
    public void autoRegisterQuietly(String assetType, String assetName, String domain,
                                    String sourceType, String sourceId) {
        try {
            register(assetType, assetName, domain, sourceType, sourceId, null);
        } catch (Exception e) {
            log.warn("资产自动登记失败（不阻断主业务）: type={}, source={}:{}", assetType, sourceType,
                    sourceId, e);
        }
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
