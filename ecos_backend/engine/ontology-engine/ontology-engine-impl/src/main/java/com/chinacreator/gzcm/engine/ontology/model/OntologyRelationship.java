package com.chinacreator.gzcm.engine.ontology.model;

import java.time.LocalDateTime;

/**
 * 本体关系持久化 POJO
 */
public class OntologyRelationship {

    private String id;
    private String sourceEntityId;
    private String targetEntityId;
    private String code;
    private String name;
    private String relationshipType;
    /** V385（OW-004）：关系描述——此前前端固定空串，现真实持久化 */
    private String description;
    /** V385（OW-004）：源实体关联字段（映射键），此前固定空串 */
    private String sourceKey;
    /** V385（OW-004）：目标实体关联字段（映射键），此前固定空串 */
    private String targetKey;
    private LocalDateTime createdAt;

    public OntologyRelationship() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSourceEntityId() { return sourceEntityId; }
    public void setSourceEntityId(String sourceEntityId) { this.sourceEntityId = sourceEntityId; }

    public String getTargetEntityId() { return targetEntityId; }
    public void setTargetEntityId(String targetEntityId) { this.targetEntityId = targetEntityId; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getRelationshipType() { return relationshipType; }
    public void setRelationshipType(String relationshipType) { this.relationshipType = relationshipType; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }

    public String getTargetKey() { return targetKey; }
    public void setTargetKey(String targetKey) { this.targetKey = targetKey; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
