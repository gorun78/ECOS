package com.chinacreator.gzcm.engine.ontology.dto;

import lombok.Data;

/**
 * 本体实体（Ontology Entity）新增/编辑 DTO。
 *
 * <p>字段对应 {@code OntologyService.createEntity / updateEntity} 实际消费的业务语义。
 * 新增时 {@code code} + {@code name} 必填，其余可选；更新时所有字段可空（null 表示不动）。
 */
@Data
public class OntologyEntitySaveDTO {

    /** 实体编码（新增必填；同 ontology 内唯一） */
    private String code;

    /** 实体名称（新增必填） */
    private String name;

    /** 实体描述（可选） */
    private String description;

    /** 实体类型（默认 MASTER） */
    private String entityType;

    /**
     * 所属域 id（E10 修复，2026-11-28）——此前 {@code POST /ontology/objects} 收到
     * {@code domainId} 却无字段承载，直接丢弃，导致建对象恒落 default 域。
     * 语义：null ＝ 未指定（不写入，库默认）；非 null ＝ 写入 {@code domain_id}。
     */
    private String domainId;
}
