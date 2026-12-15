package com.chinacreator.gzcm.engine.data.pipeline;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管道模板目录 —— ETL 算子整理一期成果的「可装载示例」（静态单源，不落库）。
 *
 * <p>模板四套，按 ECOS 数据湖分层目标组织（数据湖存储分层规范 §一 五层）：
 * <ol>
 *   <li>{@code RAW 日增量落湖}：SOURCE_JDBC → SINK_MINIO（规范对象 key，zone=STRUCTURED）；</li>
 *   <li>{@code CURATED 清洗入库}：SOURCE_JDBC → FILTER → DISTINCT → SELECT → OUTPUT_OBJECT(ecos_dw)；</li>
 *   <li>{@code APPLICATION 聚合指标}：SOURCE_MINIO → AGGREGATE → SORT → OUTPUT_OBJECT(ecos_dw)；</li>
 *   <li>{@code 非结构化解析}：SOURCE_MINIO(UNSTRUCTURED) → TRANSFORM_DOC_PARSE（落 ecos_dw.doc/doc_chunk）。</li>
 * </ol>
 *
 * <p>模板只提供结构与示例配置；datasourceId/docId 等环境相关值留空，由使用者在属性面板补充。
 *
 * @author DataBridge Datanet Team
 */
@Service
public class PipelineTemplateService {

    /**
     * 列出全部模板。
     */
    public List<PipelineTemplateVO> listTemplates() {
        List<PipelineTemplateVO> templates = new ArrayList<>();
        templates.add(rawIngestTemplate());
        templates.add(curatedCleansingTemplate());
        templates.add(applicationAggregateTemplate());
        templates.add(unstructuredParseTemplate());
        return templates;
    }

    /** RAW：外部表 → 近源层（MinIO raw/structured/...）。 */
    private PipelineTemplateVO rawIngestTemplate() {
        PipelineTemplateVO tpl = new TemplateVOBuilder("raw-daily-ingest", "RAW 日增量落湖",
                "外部库表经 SOURCE_JDBC 读取后原样落近源层（raw/structured/{source}/{table}/dt=.../），"
                        + "登记 layer=RAW、zone=STRUCTURED。先填数据源与 SQL，再按需调表名。", "RAW")
                .node("src", "SOURCE_JDBC", cfg("sql", "SELECT * FROM orders", "fetchSize", 1000), List.of(), 80, 160)
                .node("sink", "SINK_MINIO", cfg("table", "orders", "format", "csv"), List.of("src"), 420, 160)
                .build();
        return tpl;
    }

    /** CURATED：采集 → 行过滤 → 去重 → 列投影 → 写 DW 层表。 */
    private PipelineTemplateVO curatedCleansingTemplate() {
        PipelineTemplateVO tpl = new TemplateVOBuilder("curated-cleansing", "CURATED 清洗入库",
                "采集后按条件过滤脏行、按业务键去重、裁剪列集，写入 ecos_dw 主题明细表"
                        + "（layer=CURATED）。过滤条件与去重键请在属性面板按业务改写。", "CURATED")
                .node("src", "SOURCE_JDBC", cfg("sql", "SELECT * FROM orders", "fetchSize", 1000), List.of(), 80, 200)
                .node("flt", "TRANSFORM_FILTER", cfg("condition", "amount >= 0 and status is not null"), List.of("src"), 340, 200)
                .node("dist", "TRANSFORM_DISTINCT", cfg("keys", List.of("id")), List.of("flt"), 600, 200)
                .node("sel", "TRANSFORM_SELECT",
                        cfg("columns", List.of("id", "status", "amount")), List.of("dist"), 860, 200)
                .node("out", "OUTPUT_OBJECT", cfg("targetTable", "ecos_dw.orders_detail"), List.of("sel"), 1120, 200)
                .build();
        return tpl;
    }

    /** APPLICATION：近源层对象 → 分组聚合 → 排序 → 写应用层聚合表。 */
    private PipelineTemplateVO applicationAggregateTemplate() {
        PipelineTemplateVO tpl = new TemplateVOBuilder("application-aggregate", "APPLICATION 聚合指标",
                "从近源层读取结构化对象，按维度分组聚合（surrogate key 由 groupBy 列给出），排序后写"
                        + "应用层聚合宽表（layer=APPLICATION，部署侧同样落 ecos_dw）。", "APPLICATION")
                .node("src", "SOURCE_MINIO", cfg("table", "orders", "format", "csv"), List.of(), 80, 200)
                .node("agg", "TRANSFORM_AGGREGATE", cfg(
                        "groupBy", List.of("region"),
                        "aggregates", List.of(
                                Map.of("fn", "sum", "column", "amount", "alias", "amount_total"),
                                Map.of("fn", "count", "column", "id", "alias", "order_cnt"))),
                        List.of("src"), 360, 200)
                .node("sort", "TRANSFORM_SORT", cfg(
                        "sortBy", List.of(Map.of("column", "amount_total", "dir", "desc"))),
                        List.of("agg"), 640, 200)
                .node("out", "OUTPUT_OBJECT", cfg("targetTable", "ecos_dw.orders_region_daily"),
                        List.of("sort"), 920, 200)
                .build();
        return tpl;
    }

    /** 非结构化：近源层原文 → 文档解析分块落 DW 层 doc/doc_chunk。 */
    private PipelineTemplateVO unstructuredParseTemplate() {
        PipelineTemplateVO tpl = new TemplateVOBuilder("unstructured-parse", "非结构化解析",
                "从近源层非结构化区（raw/unstructured/{source}/{docId}/）读取原文，解析分块后写入"
                        + " ecos_dw.doc / doc_chunk（layer=CURATED）。填入 docId 即可运行。", "CURATED")
                .node("src", "SOURCE_MINIO", cfg("zone", "UNSTRUCTURED", "docId", "doc-1", "source", "kb"),
                        List.of(), 80, 200)
                .node("parse", "TRANSFORM_DOC_PARSE", cfg("docId", "doc-1", "chunkSize", 512, "chunkOverlap", 64),
                        List.of("src"), 400, 200)
                .build();
        return tpl;
    }

    /** 便捷：按可变参数组装配置 Map。 */
    private static Map<String, Object> cfg(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    /** 模板构建器：链式 node() 收敛组装样板代码。 */
    private static final class TemplateVOBuilder {
        private final PipelineTemplateVO tpl = new PipelineTemplateVO();
        private final List<PipelineTemplateVO.TemplateNode> nodes = new ArrayList<>();

        TemplateVOBuilder(String id, String name, String description, String targetLayer) {
            tpl.setId(id);
            tpl.setName(name);
            tpl.setDescription(description);
            tpl.setTargetLayer(targetLayer);
            tpl.setNodes(nodes);
        }

        TemplateVOBuilder node(String nodeId, String type, Map<String, Object> config,
                               List<String> dependsOn, double x, double y) {
            PipelineTemplateVO.TemplateNode n = new PipelineTemplateVO.TemplateNode();
            n.setNodeId(nodeId);
            n.setType(type);
            n.setConfig(config);
            n.setDependsOn(dependsOn);
            n.setPositionX(x);
            n.setPositionY(y);
            nodes.add(n);
            return this;
        }

        PipelineTemplateVO build() {
            return tpl;
        }
    }
}
