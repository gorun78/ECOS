package com.chinacreator.gzcm.engine.data.pipeline;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 管道模板 VO —— 编辑器「从模板新建」的数据源。
 *
 * <p>模板为静态目录（不落库）：算子整理一期的 17 类节点组合示例，
 * 覆盖 ECOS 数据湖五层链路（RAW 采集 / CURATED 清洗 / APPLICATION 聚合 / 非结构化解析）。
 *
 * @author DataBridge Datanet Team
 */
@Data
public class PipelineTemplateVO {

    /** 模板标识（稳定，前端装载用） */
    private String id;

    /** 模板名称（i18n key 或中文名，前端按 id 本地化优先） */
    private String name;

    /** 模板说明 */
    private String description;

    /** 目标分层（RAW / CURATED / APPLICATION），用于编辑器提示 */
    private String targetLayer;

    /** 节点清单（nodeId/type/config/position/dependsOn） */
    private List<TemplateNode> nodes;

    /** 模板节点。 */
    @Data
    public static class TemplateNode {

        /** 模板内节点 ID（装载时由前端重写为画布 ID） */
        private String nodeId;

        /** 节点类型 */
        private String type;

        /** 节点配置 */
        private Map<String, Object> config;

        /** 依赖上游（模板内 nodeId） */
        private List<String> dependsOn;

        /** 画布初始横坐标 */
        private double positionX;

        /** 画布初始纵坐标 */
        private double positionY;
    }
}
