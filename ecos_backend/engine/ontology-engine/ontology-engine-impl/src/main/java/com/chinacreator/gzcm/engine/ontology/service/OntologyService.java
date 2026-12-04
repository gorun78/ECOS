package com.chinacreator.gzcm.engine.ontology.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityDependenciesVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityDetailVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntitySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertyVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipGraphVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipSaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipValidateVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyVO;
import com.chinacreator.gzcm.engine.ontology.model.OntologyEntity;
import com.chinacreator.gzcm.engine.ontology.model.OntologyProperty;
import com.chinacreator.gzcm.engine.ontology.model.OntologyRelationship;
import com.chinacreator.gzcm.engine.ontology.model.OntologyRule;
import com.chinacreator.gzcm.engine.ontology.model.OntologyAction;
import com.chinacreator.gzcm.engine.ontology.model.OntologyDomain;
import com.chinacreator.gzcm.engine.ontology.model.OntologyVersion;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyRepository;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyRuleRepository;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyDomainRepository;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyVersionRepository;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyMappingStore;
import com.chinacreator.gzcm.runtime.core.cache.CacheJson;
import com.chinacreator.gzcm.runtime.core.cache.CacheKey;
import com.chinacreator.gzcm.runtime.core.cache.RuntimeCacheManager;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * 本体业务服务 — 将 Entity/Property/Relationship 转为 Map 返回给 Controller
 */
@Service
public class OntologyService {

    private static final Logger log = LoggerFactory.getLogger(OntologyService.class);

    /** 14 类矩阵 #7「本体映射」缓存域（权威源 = 业务 DB + 已发布 Git 版本）。 */
    static final String CACHE_DOMAIN = "ontology";
    static final String TYPE_ONTOLOGY_LIST = "ontology-list";
    static final String TYPE_RELATION_LIST = "ontology-relationship-list";
    static final String TYPE_RELATION_GRAPH = "ontology-relationship-graph";
    static final String SCOPE_GLOBAL = "global";
    static final long CACHE_TTL_SECONDS = 300L;

    private static final TypeReference<List<OntologyVO>> ONTOLOGY_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<OntologyRelationshipVO>> RELATION_LIST_TYPE = new TypeReference<>() {
    };

    /** Runtime 缓存（缺席时逐次回源，不影响正确性）。 */
    @Autowired(required = false)
    private ObjectProvider<RuntimeCacheManager> cacheProvider;

    private final OntologyRepository repository;
    private final OntologyMappingStore mappingStore;

    /** 域解析（D136）：/domains/{domainCode}/entities 需把 domainCode 换成 domain_id。 */
    @Autowired(required = false)
    private ObjectProvider<OntologyDomainRepository> domainRepositoryProvider;

    public OntologyService(OntologyRepository repository, OntologyMappingStore mappingStore) {
        this.repository = repository;
        this.mappingStore = mappingStore;
    }

    private Optional<OntologyDomain> resolveDomain(String domainCodeOrId) {
        OntologyDomainRepository repo = domainRepositoryProvider != null
            ? domainRepositoryProvider.getIfAvailable() : null;
        if (repo == null || domainCodeOrId == null || domainCodeOrId.isBlank()) {
            return Optional.empty();
        }
        return repo.findByCode(domainCodeOrId).or(() -> repo.findById(domainCodeOrId));
    }

    /**
     * 业务主键：委托仓库按目标表既有最大后缀自增（重启安全）；方法级加锁避免并发取到同一序号。
     *
     * @param prefix 主键前缀（ent / prop / rel）
     * @param table  目标表名（仓库侧白名单校验）
     */
    private synchronized String nextId(String prefix, String table) {
        return repository.nextId(prefix, table);
    }

    // ═══════════════ Strong-Typed Facades (T16-1, 2026-09-12) ═══════════════════
    // 旧 Map 签名方法保留（Wave31 / OntologyProposalController / OntologyDomainApiController 调用方）；
    // 新增 DTO/VO 签名作 Controller 入参出参唯一消费路径。字段与语义与旧 method 完全一致。

    // ═══════════════ Entity (强类型路径) ═══════════════════

    /**
     * 列出本体下的对象类型。
     *
     * <p><b>D133（2026-11-16 验证）</b>：ontologyId 为空 ⇒ 返回全量实体。此前空串直接进
     * {@code findEntitiesByOntology("")}，SQL 变成 {@code WHERE ontology_id = ''}，
     * 而库里实体挂的是 {@code ont001}，于是 /api/v1/ontology/objects 与
     * /api/v1/ontology/mappings/objects 两个端点恒返回空数组（Javadoc 承诺的"全量"没有兑现）。
     * 非空时语义不变，仍是按本体过滤。</p>
     */
    public List<OntologyEntityVO> listEntitiesVO(String ontologyId) {
        List<OntologyEntity> entities = (ontologyId == null || ontologyId.isBlank())
            ? repository.findAllEntities()
            : repository.findEntitiesByOntology(ontologyId);
        return entities.stream()
            .map(this::entityToVO)
            .collect(Collectors.toList());
    }

    public OntologyEntityVO createEntity(String ontologyId, OntologyEntitySaveDTO dto) {
        OntologyEntity entity = new OntologyEntity();
        String id = nextId("ent", "ecos_ontology_entity");
        entity.setId(id);
        entity.setOntologyId(ontologyId);
        entity.setCode(dto.getCode() != null ? dto.getCode() : "");
        entity.setName(dto.getName() != null ? dto.getName() : "");
        entity.setDescription(dto.getDescription() != null ? dto.getDescription() : "");
        entity.setEntityType(dto.getEntityType() != null ? dto.getEntityType() : "MASTER");
        // E10（2026-11-28）：domainId 落库（此前 DTO 层面即被丢弃）
        if (dto.getDomainId() != null && !dto.getDomainId().isBlank()) {
            entity.setDomainId(dto.getDomainId());
        }
        entity.setSortOrder(1);
        try {
            repository.insertEntity(entity);
        } catch (DuplicateKeyException e) {
            log.warn("Entity unique constraint violation: {} in ontology {}", entity.getCode(), ontologyId);
            throw e;
        }
        log.info("Ontology entity created: {} [{}] domainId={}", id, entity.getCode(), entity.getDomainId());
        return entityToVO(entity);
    }

    /**
     * 列出指定域下的实体（D136）。
     * <p>此前 {@code /ecos/ontologies/domains/{domainCode}/entities} 把 domainCode 当 ontologyId
     * 传给 {@link #listEntitiesVO(String)}，SQL 变成 {@code WHERE ontology_id = '<域码>'}——
     * 与该路由的语义无关，正常实体（ontology_id = ont001）全部查不到。
     * 现在按域解析后用 {@code domain_id} 关联。
     *
     * @return 域不存在时返回 {@code Optional.empty()}（调用方给 404，不静默返回空数组）
     */
    public Optional<List<OntologyEntityVO>> listEntitiesByDomainVO(String domainCode) {
        return resolveDomain(domainCode).map(domain -> repository.findEntitiesByDomain(domain.getCode())
            .stream().map(this::entityToVO).collect(Collectors.toList()));
    }

    /**
     * 在指定域下创建实体（D136）。
     * <p>此前把 domainCode 写进 {@code ontology_id} 而 {@code domain_id} 留空，导致该实体
     * 用"按域查询"永远查不到。现在 {@code domain_id} 落解析出的域主键；{@code ontology_id}
     * 仍写域码（V200 已把本体主表并入域表，域码即该表内可读的业务归属键）。
     *
     * @return 域不存在时返回 {@code Optional.empty()}
     */
    public Optional<OntologyEntityVO> createEntityInDomain(String domainCode, OntologyEntitySaveDTO dto) {
        return resolveDomain(domainCode).map(domain -> {
            OntologyEntity entity = new OntologyEntity();
            entity.setId(nextId("ent", "ecos_ontology_entity"));
            entity.setOntologyId(domain.getCode());
            entity.setDomainId(domain.getId());
            entity.setCode(dto.getCode() != null ? dto.getCode() : "");
            entity.setName(dto.getName() != null ? dto.getName() : "");
            entity.setDescription(dto.getDescription() != null ? dto.getDescription() : "");
            entity.setEntityType(dto.getEntityType() != null ? dto.getEntityType() : "MASTER");
            entity.setSortOrder(1);
            repository.insertEntity(entity);
            log.info("Entity created in domain {}: {} [{}]", domain.getCode(), entity.getId(), entity.getCode());
            return entityToVO(entity);
        });
    }

    /** OW-001：父对象归属校验失败（跨本体/跨实体伪造父 ID）。 */
    public static class OwnershipViolationException extends RuntimeException {
        public OwnershipViolationException(String message) { super(message); }
    }

    /**
     * OW-001：校验实体确属给定本体（ontologyId 空 = 不校验，兼容域-scoped 调用）。
     *
     * @throws OwnershipViolationException 实体不存在或不属于该本体
     */
    private OntologyEntity requireEntityOwnedBy(String entityId, String ontologyId) {
        OntologyEntity entity = repository.findEntityById(entityId)
            .orElseThrow(() -> new OwnershipViolationException("ONT-001: Entity '" + entityId + "' not found"));
        if (ontologyId != null && !ontologyId.isBlank()
                && !ontologyId.equals(entity.getOntologyId())) {
            throw new OwnershipViolationException(
                "ONT-403: Entity '" + entityId + "' does not belong to ontology '" + ontologyId + "'");
        }
        return entity;
    }

    /**
     * OW-001：更新实体 — 先校验归属（路径 ontologyId ↔ entityId），再修改；
     * 校验与修改在同一请求线程内紧邻执行（无事务下的最小竞态窗口，见 OW-006 说明）。
     */
    public Optional<OntologyEntityVO> updateEntityOwned(String ontologyId, String entityId, OntologyEntitySaveDTO dto) {
        requireEntityOwnedBy(entityId, ontologyId);
        return updateEntity(entityId, dto);
    }

    /** OW-001：删除实体 — 归属校验后级联（归属校验与级联在同一事务内，见 {@link #deleteEntity}）。 */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public boolean deleteEntityOwned(String ontologyId, String entityId) {
        requireEntityOwnedBy(entityId, ontologyId);
        return deleteEntity(entityId);
    }

    public Optional<OntologyEntityVO> updateEntity(String entityId, OntologyEntitySaveDTO dto) {        return repository.findEntityById(entityId).map(existing -> {
            repository.updateEntity(entityId, dto.getCode(), dto.getName(),
                dto.getDescription(), dto.getEntityType());
            // E11（2026-11-28）：DTO 带 domainId 时同步改域（domain_id 与 domain 双列一致）
            if (dto.getDomainId() != null && !dto.getDomainId().isBlank()) {
                repository.updateEntityDomain(entityId, dto.getDomainId());
            }
            return repository.findEntityById(entityId).map(this::entityToVO).orElse(null);
        });
    }

    public OntologyEntityDetailVO getEntityDetailVO(String entityId) {
        return repository.findEntityById(entityId).map(entity -> {
            OntologyEntityDetailVO vo = new OntologyEntityDetailVO();
            vo.setId(entity.getId());
            vo.setOntologyId(entity.getOntologyId());
            vo.setCode(entity.getCode());
            vo.setName(entity.getName());
            vo.setDescription(entity.getDescription());
            vo.setEntityType(entity.getEntityType());
            vo.setDomainId(entity.getDomainId());
            vo.setSortOrder(entity.getSortOrder());
            vo.setMapping(mappingStore.store.get(entity.getId()));
            vo.setCreatedAt(entity.getCreatedAt() != null ? entity.getCreatedAt().toString() : null);
            vo.setUpdatedAt(entity.getUpdatedAt() != null ? entity.getUpdatedAt().toString() : null);
            vo.setProperties(listProperties(entityId));
            vo.setRelationships(listEntityRelationships(entityId));
            vo.setRules(new java.util.ArrayList<>());
            vo.setActions(new java.util.ArrayList<>());
            return vo;
        }).orElse(null);
    }

    public OntologyEntityDependenciesVO getEntityDependenciesVO(String entityId) {
        OntologyEntityDependenciesVO vo = new OntologyEntityDependenciesVO();
        vo.setEntityId(entityId);
        List<OntologyRelationship> rels = repository.findRelationshipsByEntity(entityId);
        java.util.Set<String> related = new java.util.HashSet<>();
        for (OntologyRelationship r : rels) {
            if (!entityId.equals(r.getSourceEntityId())) related.add(r.getSourceEntityId());
            if (!entityId.equals(r.getTargetEntityId())) related.add(r.getTargetEntityId());
        }
        vo.setRelatedEntities(new java.util.ArrayList<>(related));
        vo.setPropertyCount(listProperties(entityId).size());
        vo.setRelationshipCount(rels.size());
        vo.setCascadingDeletes(List.of("properties", "relationships", "actions"));
        return vo;
    }

    // ═══════════════ Property (强类型路径) ═══════════════════

    public List<OntologyPropertyVO> listPropertiesVO(String entityId) {
        return repository.findPropertiesByEntity(entityId).stream()
            .map(this::propToVO)
            .collect(Collectors.toList());
    }

    /** OW-003/OW-007：按属性 ID 回读完整 VO（验收测试与详情端点共用）。 */
    public OntologyPropertyVO findPropertyVO(String propId) {
        return repository.findPropertyById(propId).map(this::propToVO).orElse(null);
    }

    /** OW-004：按关系 ID 回读完整 VO。 */
    public OntologyRelationshipVO findRelationshipVO(String relId) {
        return repository.findRelationshipById(relId).map(this::relToVO).orElse(null);
    }

    /** OW-010：双列一致性检查（只读；limit 收敛 1..500）。 */
    public List<Map<String, Object>> findDomainInconsistencies(int limit) {
        int safe = Math.min(Math.max(limit, 1), 500);
        return repository.findDomainInconsistencies(safe);
    }

    /** OW-010：带归属校验的改域（写侧保证双列同写，漂移消除）。 */
    public boolean updateEntityDomainOwned(String ontologyId, String entityId, String domainId) {
        // ontologyId 为空仅校验实体存在（requireEntityOwnedBy 对空 ontologyId 跳过归属分支）
        requireEntityOwnedBy(entityId, ontologyId);
        return repository.updateEntityDomain(entityId, domainId) > 0;
    }

    /**
     * OW-001：属性更新 — 校验属性确属路径 entityId，再全字段更新（OW-003/OW-007）。
     *
     * @throws OwnershipViolationException 属性不存在或不属于该实体
     */
    public OntologyPropertyVO updatePropertyOwned(String entityId, String propId, OntologyPropertySaveDTO dto) {
        OntologyProperty existing = repository.findPropertyById(propId)
            .orElseThrow(() -> new OwnershipViolationException("ONT-001: Property '" + propId + "' not found"));
        if (entityId != null && !entityId.isBlank() && !entityId.equals(existing.getEntityId())) {
            throw new OwnershipViolationException(
                "ONT-403: Property '" + propId + "' does not belong to entity '" + entityId + "'");
        }
        OntologyProperty patch = new OntologyProperty();
        patch.setCode(dto.getCode());
        patch.setName(dto.getName());
        patch.setDescription(dto.getDescription());
        patch.setPropertyType(dto.getPropertyType());
        patch.setRequiredFlag(dto.getRequiredFlag() != null ? dto.getRequiredFlag() : 0);
        patch.setSearchableFlag(dto.getSearchableFlag() != null ? dto.getSearchableFlag() : 0);
        patch.setUniqueFlag(dto.getUniqueFlag() != null ? dto.getUniqueFlag() : 0);
        patch.setPrimaryKeyFlag(dto.getPrimaryKeyFlag() != null ? dto.getPrimaryKeyFlag() : 0);
        patch.setEnumValues(dto.getEnumValues());
        patch.setDefaultValue(dto.getDefaultValue());
        patch.setValidationRule(dto.getValidationRule());
        patch.setRefEntityCode(dto.getRefEntityCode());
        patch.setMaxLength(dto.getMaxLength());
        patch.setMinValue(dto.getMinValue());
        patch.setMaxValue(dto.getMaxValue());
        patch.setFunctionType(dto.getFunctionType());
        patch.setFunctionExpression(dto.getFunctionExpression());
        repository.updatePropertyFull(propId, patch);
        return repository.findPropertyById(propId).map(this::propToVO).orElse(null);
    }

    /** OW-001：属性删除 — 校验属性确属路径 entityId。 */
    public boolean deletePropertyOwned(String entityId, String propId) {
        OntologyProperty existing = repository.findPropertyById(propId)
            .orElseThrow(() -> new OwnershipViolationException("ONT-001: Property '" + propId + "' not found"));
        if (entityId != null && !entityId.isBlank() && !entityId.equals(existing.getEntityId())) {
            throw new OwnershipViolationException(
                "ONT-403: Property '" + propId + "' does not belong to entity '" + entityId + "'");
        }
        return repository.deleteProperty(propId) > 0;
    }

    /** OW-001：关系删除 — 校验关系确属路径 entityId（source 或 target 任一端）。 */
    public boolean deleteRelationshipOwned(String entityId, String relId) {
        OntologyRelationship existing = repository.findRelationshipById(relId)
            .orElseThrow(() -> new OwnershipViolationException("ONT-001: Relationship '" + relId + "' not found"));
        if (entityId != null && !entityId.isBlank()
                && !entityId.equals(existing.getSourceEntityId())
                && !entityId.equals(existing.getTargetEntityId())) {
            throw new OwnershipViolationException(
                "ONT-403: Relationship '" + relId + "' does not involve entity '" + entityId + "'");
        }
        return deleteRelationship(relId);
    }

    public OntologyPropertyVO createProperty(String entityId, OntologyPropertySaveDTO dto) {
        // OW-001：创建属性前校验实体存在（避免给不存在实体挂属性）
        requireEntityOwnedBy(entityId, null);
        OntologyProperty prop = new OntologyProperty();
        String id = nextId("prop", "ecos_ontology_property");
        prop.setId(id);
        prop.setEntityId(entityId);
        prop.setCode(dto.getCode() != null ? dto.getCode() : "");
        prop.setName(dto.getName() != null ? dto.getName() : "");
        prop.setDescription(dto.getDescription());
        prop.setPropertyType(dto.getPropertyType() != null ? dto.getPropertyType() : "STRING");
        prop.setRequiredFlag(dto.getRequiredFlag() != null ? dto.getRequiredFlag() : 0);
        prop.setSearchableFlag(dto.getSearchableFlag() != null ? dto.getSearchableFlag() : 0);
        prop.setUniqueFlag(dto.getUniqueFlag() != null ? dto.getUniqueFlag() : 0);
        prop.setPrimaryKeyFlag(dto.getPrimaryKeyFlag() != null ? dto.getPrimaryKeyFlag() : 0);
        prop.setSortOrder(1);
        prop.setEnumValues(dto.getEnumValues() != null ? dto.getEnumValues() : "");
        prop.setDefaultValue(dto.getDefaultValue() != null ? dto.getDefaultValue() : "");
        prop.setValidationRule(dto.getValidationRule() != null ? dto.getValidationRule() : "");
        prop.setRefEntityCode(dto.getRefEntityCode() != null ? dto.getRefEntityCode() : "");
        prop.setMaxLength(dto.getMaxLength());
        prop.setMinValue(dto.getMinValue());
        prop.setMaxValue(dto.getMaxValue());
        prop.setFunctionType(dto.getFunctionType() != null ? dto.getFunctionType() : "");
        prop.setFunctionExpression(dto.getFunctionExpression() != null ? dto.getFunctionExpression() : "");
        try {
            repository.insertProperty(prop);
        } catch (DuplicateKeyException e) {
            log.warn("Property unique constraint violation: {} on entity {}", prop.getCode(), entityId);
            throw e;
        }
        log.info("Property created: {} [{}] for entity {}", id, prop.getCode(), entityId);
        return propToVO(prop);
    }

    public Optional<OntologyPropertyVO> updateProperty(String propId, OntologyPropertySaveDTO dto) {
        return repository.findPropertyById(propId).map(existing -> {
            repository.updateProperty(propId, dto.getCode(), dto.getName(), dto.getDescription(), dto.getPropertyType(),
                dto.getRequiredFlag(), dto.getSearchableFlag(), dto.getUniqueFlag(),
                dto.getFunctionType(), dto.getFunctionExpression());
            return repository.findPropertyById(propId).map(this::propToVO).orElse(null);
        });
    }

    // ═══════════════ Relationship (强类型路径) ═══════════════════

    public List<OntologyRelationshipVO> listEntityRelationshipsVO(String entityId) {
        return repository.findRelationshipsByEntity(entityId).stream()
            .map(this::relToVO)
            .collect(Collectors.toList());
    }

    public List<OntologyRelationshipVO> listAllRelationshipsVO() {
        CacheKey key = cacheKey(TYPE_RELATION_LIST, "all");
        List<OntologyRelationshipVO> cached = CacheJson.read(stringOf(key), RELATION_LIST_TYPE);
        if (cached != null) {
            return cached;
        }
        List<OntologyRelationshipVO> loaded = repository.findAllRelationships().stream()
                .map(this::relToVO)
                .collect(Collectors.toList());
        store(key, loaded);
        return loaded;
    }

    /** OW-004：关系类型闭集（OW-004 验收：未知枚举显式报错，不默认降级为 ONE_TO_MANY）。 */
    public static final java.util.Set<String> VALID_RELATIONSHIP_TYPES = java.util.Set.of(
        "ONE_TO_ONE", "ONE_TO_MANY", "MANY_TO_ONE", "MANY_TO_MANY");

    public OntologyRelationshipVO createRelationship(String sourceEntityId, OntologyRelationshipSaveDTO dto) {
        // OW-001：源实体必须存在；目标实体必须存在且与源实体属于同一本体（禁跨本体连边）
        OntologyEntity source = requireEntityOwnedBy(sourceEntityId, null);
        String targetId = dto.getTargetEntityId();
        if (targetId == null || targetId.isBlank()) {
            throw new IllegalArgumentException("ONT-002: targetEntityId 不能为空");
        }
        OntologyEntity target = requireEntityOwnedBy(targetId, null);
        if (source.getOntologyId() != null && target.getOntologyId() != null
                && !source.getOntologyId().equals(target.getOntologyId())) {
            throw new OwnershipViolationException("ONT-403: 跨本体关系禁止——source 属本体 '"
                    + source.getOntologyId() + "'，target 属本体 '" + target.getOntologyId() + "'");
        }
        OntologyRelationship rel = new OntologyRelationship();
        String id = nextId("rel", "ecos_ontology_relationship");
        rel.setId(id);
        rel.setSourceEntityId(sourceEntityId);
        rel.setTargetEntityId(dto.getTargetEntityId() != null ? dto.getTargetEntityId() : "");
        rel.setCode(dto.getCode() != null ? dto.getCode() : "");
        rel.setName(dto.getName() != null ? dto.getName() : "");
        // V385（OW-004）：描述与映射键不再丢弃；未知关系类型显式拒绝（禁静默降级为 ONE_TO_MANY）
        rel.setDescription(dto.getDescription());
        rel.setSourceKey(dto.getSourceKey());
        rel.setTargetKey(dto.getTargetKey());
        String relType = dto.getRelationshipType();
        if (relType != null && !relType.isBlank() && !VALID_RELATIONSHIP_TYPES.contains(relType)) {
            throw new IllegalArgumentException("ONT-030: 未知关系类型 '" + relType
                    + "'（合法值: " + VALID_RELATIONSHIP_TYPES + "）");
        }
        rel.setRelationshipType(relType != null && !relType.isBlank() ? relType : "ONE_TO_MANY");
        try {
            repository.insertRelationship(rel);
        } catch (DuplicateKeyException e) {
            log.warn("Relationship unique constraint violation: {} {}→{}",
                    rel.getCode(), sourceEntityId, rel.getTargetEntityId());
            throw e;
        }
        log.info("Relationship created: {} [{}] {}→{}", id, rel.getCode(), sourceEntityId, rel.getTargetEntityId());
        evictRelationshipCaches();
        return relToVO(rel);
    }

    /** 强类型版本的关系校验（仅 source/target 两个 String，无 Map 中间结构）。 */
    public OntologyRelationshipValidateVO validateRelationshipVO(String sourceEntityId, String targetEntityId) {
        boolean hasCycle = validateAsBoolean(sourceEntityId, targetEntityId);
        OntologyRelationshipValidateVO vo = new OntologyRelationshipValidateVO();
        vo.setHasCycle(hasCycle);
        vo.setMessage(hasCycle ? "ONT-003: Relationship would introduce a cycle" : "Relationship is valid");
        return vo;
    }

    /** 关系图谱（强类型版）。 */
    public OntologyRelationshipGraphVO getRelationshipGraphVO() {
        CacheKey key = cacheKey(TYPE_RELATION_GRAPH, "all");
        OntologyRelationshipGraphVO cached = CacheJson.read(stringOf(key), OntologyRelationshipGraphVO.class);
        if (cached != null) {
            return cached;
        }
        List<Map<String, Object>> edges = repository.findAllRelationshipEdges();
        java.util.Set<String> nodeIds = new java.util.LinkedHashSet<>();
        for (Map<String, Object> e : edges) {
            nodeIds.add(String.valueOf(e.get("source")));
            nodeIds.add(String.valueOf(e.get("target")));
        }
        OntologyRelationshipGraphVO vo = new OntologyRelationshipGraphVO();
        List<OntologyRelationshipGraphVO.GraphNode> nodes = nodeIds.stream().map(id -> {
            OntologyRelationshipGraphVO.GraphNode n = new OntologyRelationshipGraphVO.GraphNode();
            n.setId(id);
            return n;
        }).collect(Collectors.toList());
        List<OntologyRelationshipGraphVO.GraphEdge> edgeVos = edges.stream().map(e -> {
            OntologyRelationshipGraphVO.GraphEdge edgeVo = new OntologyRelationshipGraphVO.GraphEdge();
            edgeVo.setSource(String.valueOf(e.get("source")));
            edgeVo.setTarget(String.valueOf(e.get("target")));
            edgeVo.setCode(String.valueOf(e.get("code")));
            return edgeVo;
        }).collect(Collectors.toList());
        vo.setNodes(nodes);
        vo.setEdges(edgeVos);
        store(key, vo);
        return vo;
    }

    // ═══════════════ Ontology (强类型路径) ═══════════════════

    public List<OntologyVO> listOntologiesVO() {
        CacheKey key = cacheKey(TYPE_ONTOLOGY_LIST, "all");
        List<OntologyVO> cached = CacheJson.read(stringOf(key), ONTOLOGY_LIST_TYPE);
        if (cached != null) {
            return cached;
        }
        List<OntologyVO> loaded = repository.findAllOntologies().stream()
                .map(this::ontologyToVO)
                .collect(Collectors.toList());
        store(key, loaded);
        return loaded;
    }

    public OntologyVO createOntology(OntologySaveDTO dto) {
        String id = java.util.UUID.randomUUID().toString().substring(0, 8);
        String code = dto.getCode() != null ? dto.getCode() : "";
        String name = dto.getName() != null ? dto.getName() : "";
        String description = dto.getDescription() != null ? dto.getDescription() : "";
        repository.insertOntology(id, code, name, description);
        log.info("Ontology created: {} [{}]", id, code);
        evictOntologyCaches();
        return ontologyToVO(repository.findOntologyById(id));
    }

    public Optional<OntologyVO> updateOntology(String id, OntologySaveDTO dto) {
        Map<String, Object> existing = repository.findOntologyById(id);
        if (existing == null) return Optional.empty();
        repository.updateOntology(id, dto.getName(), dto.getDescription(), dto.getStatus());
        evictOntologyCaches();
        return Optional.ofNullable(ontologyToVO(repository.findOntologyById(id)));
    }

    // ═══════════════ Strong-Typed Converters (T16-1) ═══════════════════

    private OntologyEntityVO entityToVO(OntologyEntity e) {
        OntologyEntityVO vo = new OntologyEntityVO();
        vo.setId(e.getId());
        vo.setOntologyId(e.getOntologyId());
        vo.setCode(e.getCode());
        vo.setName(e.getName());
        vo.setDescription(e.getDescription());
        vo.setEntityType(e.getEntityType());
        vo.setDomainId(e.getDomainId());
        vo.setSortOrder(e.getSortOrder());
        vo.setMapping(mappingStore.store.get(e.getId()));
        vo.setCreatedAt(e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
        vo.setUpdatedAt(e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : null);
        return vo;
    }

    private OntologyPropertyVO propToVO(OntologyProperty p) {
        OntologyPropertyVO vo = new OntologyPropertyVO();
        vo.setId(p.getId());
        vo.setEntityId(p.getEntityId());
        vo.setCode(p.getCode());
        vo.setName(p.getName());
        vo.setDescription(p.getDescription());
        vo.setPropertyType(p.getPropertyType());
        vo.setRequiredFlag(p.getRequiredFlag());
        vo.setSearchableFlag(p.getSearchableFlag());
        vo.setUniqueFlag(p.getUniqueFlag());
        vo.setPrimaryKeyFlag(p.getPrimaryKeyFlag());
        vo.setSortOrder(p.getSortOrder());
        vo.setEnumValues(p.getEnumValues());
        vo.setDefaultValue(p.getDefaultValue());
        vo.setValidationRule(p.getValidationRule());
        vo.setRefEntityCode(p.getRefEntityCode());
        vo.setMaxLength(p.getMaxLength());
        vo.setMinValue(p.getMinValue());
        vo.setMaxValue(p.getMaxValue());
        vo.setFunctionType(p.getFunctionType());
        vo.setFunctionExpression(p.getFunctionExpression());
        vo.setCreatedAt(p.getCreatedAt() != null ? p.getCreatedAt().toString() : null);
        vo.setUpdatedAt(p.getUpdatedAt() != null ? p.getUpdatedAt().toString() : null);
        return vo;
    }

    private OntologyRelationshipVO relToVO(OntologyRelationship r) {
        OntologyRelationshipVO vo = new OntologyRelationshipVO();
        vo.setId(r.getId());
        vo.setSourceEntityId(r.getSourceEntityId());
        vo.setTargetEntityId(r.getTargetEntityId());
        vo.setCode(r.getCode());
        vo.setName(r.getName());
        vo.setRelationshipType(r.getRelationshipType());
        vo.setDescription(r.getDescription());
        vo.setSourceKey(r.getSourceKey());
        vo.setTargetKey(r.getTargetKey());
        vo.setCreatedAt(r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
        return vo;
    }

    private OntologyVO ontologyToVO(Map<String, Object> raw) {
        if (raw == null) return null;
        OntologyVO vo = new OntologyVO();
        vo.setId(asString(raw.get("id")));
        vo.setCode(asString(raw.get("code")));
        vo.setName(asString(raw.get("name")));
        vo.setVersion(asString(raw.get("version")));
        vo.setDescription(asString(raw.get("description")));
        vo.setStatus(asString(raw.get("status")));
        vo.setCreatedAt(asString(raw.get("created_at")));
        vo.setUpdatedAt(asString(raw.get("updated_at")));
        return vo;
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /** 内部辅助：跑一次 DFS 闭环检测，返回 boolean（与旧 validateRelationship 行为一致）。 */
    private boolean validateAsBoolean(String sourceEntityId, String targetEntityId) {
        List<Map<String, Object>> edges = repository.findAllRelationshipEdges();
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("source", sourceEntityId);
        pending.put("target", targetEntityId);
        pending.put("code", "PENDING");
        edges.add(pending);
        java.util.Set<String> visited = new java.util.HashSet<>();
        java.util.Set<String> inStack = new java.util.HashSet<>();
        return hasCycleDFS(sourceEntityId, edges, visited, inStack);
    }

    // ═══════════════ Entity ═══════════════════

    public List<Map<String, Object>> listEntities(String ontologyId) {
        return repository.findEntitiesByOntology(ontologyId).stream()
            .map(this::entityToMap)
            .collect(Collectors.toList());
    }

    /**
     * 实体行视图（11 键；与 {@link #entityToMap} 同键同序，mapping 为关联映射配置文档）。
     */
    public record OntologyEntityRow(String id, String ontologyId, String code, String name,
                                    String description, String entityType, String domainId,
                                    Object mapping, Integer sortOrder, String createdAt,
                                    String updatedAt) {
    }

    /**
     * 列出所有对象类型（ObjectType）— 返回全部实体，含 mapping + domainId 字段。
     * 供 /api/v1/ontology/objects 端点使用。
     */
    public List<OntologyEntityRow> listAllObjects() {
        return repository.findAllEntities().stream()
            .map(this::entityToRow)
            .collect(Collectors.toList());
    }

    private OntologyEntityRow entityToRow(OntologyEntity e) {
        Map<String, Object> m = entityToMap(e);
        return new OntologyEntityRow((String) m.get("id"), (String) m.get("ontologyId"),
                (String) m.get("code"), (String) m.get("name"), (String) m.get("description"),
                (String) m.get("entityType"), (String) m.get("domainId"), m.get("mapping"),
                (Integer) m.get("sortOrder"), (String) m.get("createdAt"), (String) m.get("updatedAt"));
    }

    public Map<String, Object> createEntity(String ontologyId, Map<String, Object> body) {
        OntologyEntity entity = new OntologyEntity();
        String id = nextId("ent", "ecos_ontology_entity");
        entity.setId(id);
        entity.setOntologyId(ontologyId);
        entity.setCode(String.valueOf(body.getOrDefault("code", "")));
        entity.setName(String.valueOf(body.getOrDefault("name", "")));
        entity.setDescription(String.valueOf(body.getOrDefault("description", "")));
        entity.setEntityType(String.valueOf(body.getOrDefault("entityType", "MASTER")));
        entity.setSortOrder(1);
        try {
            repository.insertEntity(entity);
        } catch (DuplicateKeyException e) {
            // Wave-6 T-25: 唯一约束冲突（如 (ontology_id, code)）→ 409
            log.warn("Entity unique constraint violation: {} in ontology {}", entity.getCode(), ontologyId);
            throw e;
        }
        log.info("Ontology entity created: {} [{}]", id, entity.getCode());
        return entityToMap(entity);
    }

    public Optional<Map<String, Object>> updateEntity(String entityId, Map<String, Object> body) {
        return repository.findEntityById(entityId).map(existing -> {
            String code = body.containsKey("code") ? String.valueOf(body.get("code")) : null;
            String name = body.containsKey("name") ? String.valueOf(body.get("name")) : null;
            String description = body.containsKey("description") ? String.valueOf(body.get("description")) : null;
            String entityType = body.containsKey("entityType") ? String.valueOf(body.get("entityType")) : null;
            repository.updateEntity(entityId, code, name, description, entityType);
            return repository.findEntityById(entityId).map(this::entityToMap).orElse(null);
        });
    }

    /**
     * 删除实体 (B1 决策)：逻辑删除 — 物理 DELETE 已改 Repository 层 UPDATE (Wave B-3 T17)。
     * Service 方法签名与 4 次级联调用形态不变；仅 Repository 层 SQL 从 DELETE 改为
     * UPDATE SET is_deleted=1, status='ARCHIVED'。Wave31OntologyConvergenceTest C1
     * verify(ontRepo).deletePropertiesByEntity / deleteRelationshipsByEntity /
     * deleteActionsByEntity / deleteEntity 4 次调用零改动仍 PASS。
     *
     * <p><b>OW-006（2026-12-03）</b>：此前 4 步各自 autocommit——任一步失败会留下
     * 「属性/关系已软删、实体仍 ACTIVE」的半删状态。现由 {@code @Transactional(rollbackFor=Exception.class)}
     * 包住（事务管理器 = runtime-core {@code MyBatisConfig#transactionManager}，
     * Controller → Service 跨 Bean 调用经代理生效；同 Bean 内部调用不经此方法时不含事务）。</p>
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public boolean deleteEntity(String entityId) {
        Optional<OntologyEntity> existing = repository.findEntityById(entityId);
        if (existing.isEmpty()) return false;
        repository.deletePropertiesByEntity(entityId);
        repository.deleteRelationshipsByEntity(entityId);
        repository.deleteActionsByEntity(entityId);
        repository.deleteEntity(entityId);
        return true;
    }

    // ═══════════════ Property ═══════════════════

    public List<Map<String, Object>> listProperties(String entityId) {
        return repository.findPropertiesByEntity(entityId).stream()
            .map(this::propToMap)
            .collect(Collectors.toList());
    }

    public Map<String, Object> createProperty(String entityId, Map<String, Object> body) {
        OntologyProperty prop = new OntologyProperty();
        String id = nextId("prop", "ecos_ontology_property");
        prop.setId(id);
        prop.setEntityId(entityId);
        prop.setCode(String.valueOf(body.getOrDefault("code", "")));
        prop.setName(String.valueOf(body.getOrDefault("name", "")));
        prop.setDescription(body.containsKey("description") ? String.valueOf(body.get("description")) : null);
        prop.setPropertyType(String.valueOf(body.getOrDefault("propertyType", "STRING")));
        prop.setRequiredFlag(toInt(body.getOrDefault("requiredFlag", 0)));
        prop.setSearchableFlag(toInt(body.getOrDefault("searchableFlag", 0)));
        prop.setUniqueFlag(toInt(body.getOrDefault("uniqueFlag", 0)));
        // OW-003：主键与唯一性各自独立（旧 Map 路径此前无主键列）
        prop.setPrimaryKeyFlag(toInt(body.getOrDefault("primaryKeyFlag", 0)));
        prop.setSortOrder(1);
        prop.setEnumValues(String.valueOf(body.getOrDefault("enumValues", "")));
        prop.setDefaultValue(String.valueOf(body.getOrDefault("defaultValue", "")));
        prop.setValidationRule(String.valueOf(body.getOrDefault("validationRule", "")));
        prop.setRefEntityCode(String.valueOf(body.getOrDefault("refEntityCode", "")));
        prop.setMaxLength(body.containsKey("maxLength") ? toInteger(body.get("maxLength")) : null);
        prop.setMinValue(body.containsKey("minValue") ? toDouble(body.get("minValue")) : null);
        prop.setMaxValue(body.containsKey("maxValue") ? toDouble(body.get("maxValue")) : null);
        prop.setFunctionType(String.valueOf(body.getOrDefault("functionType", "")));
        prop.setFunctionExpression(String.valueOf(body.getOrDefault("functionExpression", "")));
        try {
            repository.insertProperty(prop);
        } catch (DuplicateKeyException e) {
            // Wave-6 T-25: 唯一约束冲突（如 (entity_id, code)）→ 409
            log.warn("Property unique constraint violation: {} on entity {}", prop.getCode(), entityId);
            throw e;
        }
        log.info("Property created: {} [{}] for entity {}", id, prop.getCode(), entityId);
        return propToMap(prop);
    }

    public Optional<Map<String, Object>> updateProperty(String propId, Map<String, Object> body) {
        return repository.findPropertyById(propId).map(existing -> {
            String code = body.containsKey("code") ? String.valueOf(body.get("code")) : null;
            String name = body.containsKey("name") ? String.valueOf(body.get("name")) : null;
            String description = body.containsKey("description") ? String.valueOf(body.get("description")) : null;
            String propertyType = body.containsKey("propertyType") ? String.valueOf(body.get("propertyType")) : null;
            Integer requiredFlag = body.containsKey("requiredFlag") ? toInt(body.get("requiredFlag")) : null;
            Integer searchableFlag = body.containsKey("searchableFlag") ? toInt(body.get("searchableFlag")) : null;
            Integer uniqueFlag = body.containsKey("uniqueFlag") ? toInt(body.get("uniqueFlag")) : null;
            String enumValues = body.containsKey("enumValues") ? String.valueOf(body.get("enumValues")) : null;
            String defaultValue = body.containsKey("defaultValue") ? String.valueOf(body.get("defaultValue")) : null;
            String validationRule = body.containsKey("validationRule") ? String.valueOf(body.get("validationRule")) : null;
            String refEntityCode = body.containsKey("refEntityCode") ? String.valueOf(body.get("refEntityCode")) : null;
            Integer maxLength = body.containsKey("maxLength") ? toInteger(body.get("maxLength")) : null;
            Double minValue = body.containsKey("minValue") ? toDouble(body.get("minValue")) : null;
            Double maxValue = body.containsKey("maxValue") ? toDouble(body.get("maxValue")) : null;
            String functionType = body.containsKey("functionType") ? String.valueOf(body.get("functionType")) : null;
            String functionExpression = body.containsKey("functionExpression") ? String.valueOf(body.get("functionExpression")) : null;
            Integer primaryKeyFlag = body.containsKey("primaryKeyFlag") ? toInt(body.get("primaryKeyFlag")) : null;
            // OW-003/OW-007：旧 Map 路径升级为全字段更新（此前 primaryKeyFlag 等元字段被静默丢弃）
            OntologyProperty patch = new OntologyProperty();
            patch.setCode(code);
            patch.setName(name);
            patch.setDescription(description);
            patch.setPropertyType(propertyType);
            patch.setRequiredFlag(requiredFlag == null ? 0 : requiredFlag);
            patch.setSearchableFlag(searchableFlag == null ? 0 : searchableFlag);
            patch.setUniqueFlag(uniqueFlag == null ? 0 : uniqueFlag);
            patch.setPrimaryKeyFlag(primaryKeyFlag == null ? 0 : primaryKeyFlag);
            patch.setEnumValues(enumValues);
            patch.setDefaultValue(defaultValue);
            patch.setValidationRule(validationRule);
            patch.setRefEntityCode(refEntityCode);
            patch.setMaxLength(maxLength);
            patch.setMinValue(minValue);
            patch.setMaxValue(maxValue);
            patch.setFunctionType(functionType);
            patch.setFunctionExpression(functionExpression);
            repository.updatePropertyFull(propId, patch);
            return repository.findPropertyById(propId).map(this::propToMap).orElse(null);
        });
    }

    public boolean deleteProperty(String propId) {
        return repository.deleteProperty(propId) > 0;
    }

    // ═══════════════ Relationship ═══════════════════

    public List<Map<String, Object>> listEntityRelationships(String entityId) {
        return repository.findRelationshipsByEntity(entityId).stream()
            .map(this::relToMap)
            .collect(Collectors.toList());
    }

    public List<Map<String, Object>> listAllRelationships() {
        return repository.findAllRelationships().stream()
            .map(this::relToMap)
            .collect(Collectors.toList());
    }

    public Map<String, Object> createRelationship(String sourceEntityId, Map<String, Object> body) {
        OntologyRelationship rel = new OntologyRelationship();
        String id = nextId("rel", "ecos_ontology_relationship");
        rel.setId(id);
        rel.setSourceEntityId(sourceEntityId);
        rel.setTargetEntityId(String.valueOf(body.getOrDefault("targetEntityId", "")));
        rel.setCode(String.valueOf(body.getOrDefault("code", "")));
        rel.setName(String.valueOf(body.getOrDefault("name", "")));
        // OW-004：旧 Map 路径同步落描述与映射键（此前丢失）
        rel.setDescription(body.containsKey("description") ? String.valueOf(body.get("description")) : null);
        rel.setSourceKey(body.containsKey("sourceKey") ? String.valueOf(body.get("sourceKey")) : null);
        rel.setTargetKey(body.containsKey("targetKey") ? String.valueOf(body.get("targetKey")) : null);
        String mapRelType = body.containsKey("relationshipType") ? String.valueOf(body.get("relationshipType")) : null;
        if (mapRelType != null && !mapRelType.isBlank() && !VALID_RELATIONSHIP_TYPES.contains(mapRelType)) {
            throw new IllegalArgumentException("ONT-030: 未知关系类型 '" + mapRelType
                    + "'（合法值: " + VALID_RELATIONSHIP_TYPES + "）");
        }
        rel.setRelationshipType(mapRelType != null && !mapRelType.isBlank() ? mapRelType : "ONE_TO_MANY");
        try {
            repository.insertRelationship(rel);
        } catch (DuplicateKeyException e) {
            // Wave-6 T-25: 唯一约束冲突（如 (sourceEntityId, targetEntityId, code)）→ 409
            log.warn("Relationship unique constraint violation: {} {}→{}",
                    rel.getCode(), sourceEntityId, rel.getTargetEntityId());
            throw e;
        }
        log.info("Relationship created: {} [{}] {}→{}", id, rel.getCode(), sourceEntityId, rel.getTargetEntityId());
        evictRelationshipCaches();
        return relToMap(rel);
    }

    public boolean deleteRelationship(String relId) {
        boolean removed = repository.deleteRelationship(relId) > 0;
        if (removed) {
            evictRelationshipCaches();
        }
        return removed;
    }

    // ═══════════════ Map Converters ═══════════════════

    private Map<String, Object> entityToMap(OntologyEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("ontologyId", e.getOntologyId());
        m.put("code", e.getCode());
        m.put("name", e.getName());
        m.put("description", e.getDescription());
        m.put("entityType", e.getEntityType());
        m.put("domainId", e.getDomainId());
        m.put("mapping", mappingStore.store.get(e.getId())); // 关联映射配置
        m.put("sortOrder", e.getSortOrder());
        m.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
        m.put("updatedAt", e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> propToMap(OntologyProperty p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("entityId", p.getEntityId());
        m.put("code", p.getCode());
        m.put("name", p.getName());
        m.put("description", p.getDescription());
        m.put("propertyType", p.getPropertyType());
        m.put("requiredFlag", p.getRequiredFlag());
        m.put("searchableFlag", p.getSearchableFlag());
        m.put("uniqueFlag", p.getUniqueFlag());
        m.put("primaryKeyFlag", p.getPrimaryKeyFlag());
        m.put("sortOrder", p.getSortOrder());
        m.put("enumValues", p.getEnumValues());
        m.put("defaultValue", p.getDefaultValue());
        m.put("validationRule", p.getValidationRule());
        m.put("refEntityCode", p.getRefEntityCode());
        m.put("maxLength", p.getMaxLength());
        m.put("minValue", p.getMinValue());
        m.put("maxValue", p.getMaxValue());
        m.put("functionType", p.getFunctionType());
        m.put("functionExpression", p.getFunctionExpression());
        m.put("createdAt", p.getCreatedAt() != null ? p.getCreatedAt().toString() : null);
        m.put("updatedAt", p.getUpdatedAt() != null ? p.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> relToMap(OntologyRelationship r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("sourceEntityId", r.getSourceEntityId());
        m.put("targetEntityId", r.getTargetEntityId());
        m.put("code", r.getCode());
        m.put("name", r.getName());
        m.put("relationshipType", r.getRelationshipType());
        // OW-004：Map 输出补齐描述与映射键（此前前端拿到恒空）
        m.put("description", r.getDescription());
        m.put("sourceKey", r.getSourceKey());
        m.put("targetKey", r.getTargetKey());
        m.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
        return m;
    }

    private static int toInt(Object val) {
        if (val instanceof Number) return ((Number) val).intValue();
        try { return Integer.parseInt(String.valueOf(val)); } catch (Exception e) { return 0; }
    }

    private static Integer toInteger(Object val) {
        if (val == null) return null;
        if (val instanceof Number) return ((Number) val).intValue();
        try { return Integer.parseInt(String.valueOf(val)); } catch (Exception e) { return null; }
    }

    private static Double toDouble(Object val) {
        if (val == null) return null;
        if (val instanceof Number) return ((Number) val).doubleValue();
        try { return Double.parseDouble(String.valueOf(val)); } catch (Exception e) { return null; }
    }

    // ═══════════════ Entity Detail / Dependencies ═══════════════════

    public Map<String, Object> getEntityDetail(String entityId) {
        return repository.findEntityById(entityId).map(entity -> {
            Map<String, Object> m = entityToMap(entity);
            m.put("properties", listProperties(entityId));
            m.put("relationships", listEntityRelationships(entityId));
            m.put("rules", new java.util.ArrayList<>()); // loaded externally
            m.put("actions", new java.util.ArrayList<>()); // loaded externally
            return m;
        }).orElse(null);
    }

    public Map<String, Object> getEntityDependencies(String entityId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("entityId", entityId);
        List<OntologyRelationship> rels = repository.findRelationshipsByEntity(entityId);
        // 直接关联的实体
        java.util.Set<String> related = new java.util.HashSet<>();
        for (OntologyRelationship r : rels) {
            if (!entityId.equals(r.getSourceEntityId())) related.add(r.getSourceEntityId());
            if (!entityId.equals(r.getTargetEntityId())) related.add(r.getTargetEntityId());
        }
        result.put("relatedEntities", new java.util.ArrayList<>(related));
        // 级联删除影响
        int propCount = listProperties(entityId).size();
        int relCount = rels.size();
        result.put("propertyCount", propCount);
        result.put("relationshipCount", relCount);
        result.put("cascadingDeletes", List.of("properties", "relationships", "actions"));
        return result;
    }

    // ═══════════════ Cycle Detection (DFS) ═══════════════════

    public Map<String, Object> validateRelationship(String sourceEntityId, String targetEntityId) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> edges = repository.findAllRelationshipEdges();
        // 添加待检边
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("source", sourceEntityId);
        pending.put("target", targetEntityId);
        pending.put("code", "PENDING");
        edges.add(pending);
        // DFS 闭环检测
        java.util.Set<String> visited = new java.util.HashSet<>();
        java.util.Set<String> inStack = new java.util.HashSet<>();
        boolean hasCycle = hasCycleDFS(sourceEntityId, edges, visited, inStack);
        result.put("hasCycle", hasCycle);
        result.put("message", hasCycle ? "ONT-003: Relationship would introduce a cycle" : "Relationship is valid");
        return result;
    }

    private boolean hasCycleDFS(String node, List<Map<String, Object>> edges,
                                 java.util.Set<String> visited, java.util.Set<String> inStack) {
        if (inStack.contains(node)) return true; // back edge → cycle
        if (visited.contains(node)) return false;
        visited.add(node);
        inStack.add(node);
        for (Map<String, Object> edge : edges) {
            String src = String.valueOf(edge.getOrDefault("source", ""));
            String tgt = String.valueOf(edge.getOrDefault("target", ""));
            if (node.equals(src)) {
                if (hasCycleDFS(tgt, edges, visited, inStack)) return true;
            }
        }
        inStack.remove(node);
        return false;
    }

    public List<Map<String, Object>> getRelationshipGraph() {
        List<Map<String, Object>> edges = repository.findAllRelationshipEdges();
        // 包装为 nodes + edges 格式供前端图谱渲染
        java.util.Set<String> nodeIds = new java.util.LinkedHashSet<>();
        for (Map<String, Object> e : edges) {
            nodeIds.add(String.valueOf(e.get("source")));
            nodeIds.add(String.valueOf(e.get("target")));
        }
        List<Map<String, Object>> nodes = nodeIds.stream().map(id -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", id);
            return n;
        }).collect(java.util.stream.Collectors.toList());
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("nodes", nodes);
        graph.put("edges", edges);
        result.add(graph);
        return result;
    }

    // ═══════════════ Ontology CRUD ═══════════════════

    public List<Map<String, Object>> listOntologies() {
        return repository.findAllOntologies();
    }

    public Map<String, Object> createOntology(Map<String, Object> body) {
        String id = java.util.UUID.randomUUID().toString().substring(0, 8);
        String code = String.valueOf(body.getOrDefault("code", ""));
        String name = String.valueOf(body.getOrDefault("name", ""));
        String description = String.valueOf(body.getOrDefault("description", ""));
        repository.insertOntology(id, code, name, description);
        log.info("Ontology created: {} [{}]", id, code);
        evictOntologyCaches();
        return repository.findOntologyById(id);
    }

    public Optional<Map<String, Object>> updateOntology(String id, Map<String, Object> body) {
        Map<String, Object> existing = repository.findOntologyById(id);
        if (existing == null) return Optional.empty();
        String name = body.containsKey("name") ? String.valueOf(body.get("name")) : null;
        String description = body.containsKey("description") ? String.valueOf(body.get("description")) : null;
        String status = body.containsKey("status") ? String.valueOf(body.get("status")) : null;
        repository.updateOntology(id, name, description, status);
        evictOntologyCaches();
        return Optional.ofNullable(repository.findOntologyById(id));
    }

    public boolean deleteOntology(String id) {
        boolean removed = repository.deleteOntology(id) > 0;
        if (removed) {
            evictOntologyCaches();
            evictRelationshipCaches();
        }
        return removed;
    }

    // ═══════════════ Ontology-scoped relationships ═══════════════════

    public List<Map<String, Object>> listRelationshipsByOntology(String ontologyId) {
        return repository.findRelationshipsByOntology(ontologyId);
    }

    // ── Runtime 缓存接线（14 类矩阵 #7；#147AJ）────────────────────────────
    // 权威源 = 业务 DB + 已发布 Git 版本；缓存只是加速副本，关闭/未命中/异常一律回源。

    private RuntimeCacheManager cache() {
        return cacheProvider == null ? null : cacheProvider.getIfAvailable();
    }

    private CacheKey cacheKey(String objectType, String objectId) {
        RuntimeCacheManager manager = cache();
        if (manager == null) {
            return null;
        }
        try {
            return manager.key(CACHE_DOMAIN, objectType, SCOPE_GLOBAL, objectId, "1");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String stringOf(CacheKey key) {
        RuntimeCacheManager manager = cache();
        return key == null || manager == null ? null : manager.getString(key).orElse(null);
    }

    private void store(CacheKey key, Object value) {
        RuntimeCacheManager manager = cache();
        if (key == null || manager == null) {
            return;
        }
        manager.putString(key, CacheJson.write(value), CACHE_TTL_SECONDS);
    }

    private void evictOntologyCaches() {
        RuntimeCacheManager manager = cache();
        if (manager != null) {
            manager.evictObject(CACHE_DOMAIN, TYPE_ONTOLOGY_LIST, "all");
        }
    }

    private void evictRelationshipCaches() {
        RuntimeCacheManager manager = cache();
        if (manager != null) {
            manager.evictObject(CACHE_DOMAIN, TYPE_RELATION_LIST, "all");
            manager.evictObject(CACHE_DOMAIN, TYPE_RELATION_GRAPH, "all");
        }
    }
}
