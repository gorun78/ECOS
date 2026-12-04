package com.chinacreator.gzcm.engine.ontology.controller;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityDependenciesVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityDetailVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntitySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyEntityVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertyVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipSaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipVO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyVO;
import com.chinacreator.gzcm.engine.ontology.service.OntologyService;

/**
 * 本体设计器 REST API — 实体/属性/关系 CRUD（PostgreSQL 持久化）。
 *
 * <h3>端点：</h3>
 * <ul>
 *   <li>GET    /api/v1/ecos/ontologies/{ontologyId}/entities       — 实体列表</li>
 *   <li>POST   /api/v1/ecos/ontologies/{ontologyId}/entities       — 创建实体</li>
 *   <li>PUT    /api/v1/ecos/ontologies/{ontologyId}/entities/{id}  — 更新实体</li>
 *   <li>DELETE /api/v1/ecos/ontologies/{ontologyId}/entities/{id}  — 删除实体</li>
 *   <li>GET    /api/v1/ecos/entities/{entityId}/properties         — 属性列表</li>
 *   <li>POST   /api/v1/ecos/entities/{entityId}/properties         — 创建属性</li>
 *   <li>PUT    /api/v1/ecos/entities/{entityId}/properties/{id}    — 更新属性</li>
 *   <li>DELETE /api/v1/ecos/entities/{entityId}/properties/{id}    — 删除属性</li>
 *   <li>GET    /api/v1/ecos/entities/{entityId}/relationships      — 实体关系</li>
 *   <li>POST   /api/v1/ecos/entities/{entityId}/relationships      — 创建关系</li>
 *   <li>DELETE /api/v1/ecos/entities/{entityId}/relationships/{id} — 删除关系</li>
 *   <li>GET    /api/v1/ecos/relationships                          — 全部关系</li>
 * </ul>
 *
 * <p>T16-1 (2026-09-12)：方法入/出参由 {@code Map<String,Object>} 改为强类型 DTO/VO
 * （{@code OntologySaveDTO / OntologyEntitySaveDTO / OntologyPropertySaveDTO /
 * OntologyRelationshipSaveDTO / Ontology*VO / Ontology*DetailVO / Ontology*DependenciesVO}），
 * 返回体保持 {@code ApiResponse<T>} 统一框架不变。
 */
@RestController
@RequestMapping("/api/v1/ecos/ontologies")
public class OntologyController {

    private static final Logger log = LoggerFactory.getLogger(OntologyController.class);

    private final OntologyService ontologyService;

    public OntologyController(OntologyService ontologyService) {
        this.ontologyService = ontologyService;
    }

    // ═══════════════ Ontology 本体 CRUD ═══════════════════

    /** 列出全部本体 —— 强类型版本。 */
    @GetMapping
    public ApiResponse<List<OntologyVO>> listOntologies() {
        return ApiResponse.success(ontologyService.listOntologiesVO());
    }

    /** 创建本体 —— 接收 {@code OntologySaveDTO}（code/name/description 必填）。 */
    @PostMapping
    public ApiResponse<OntologyVO> createOntology(@RequestBody OntologySaveDTO dto) {
        OntologyVO ont = ontologyService.createOntology(dto);
        // D54（2026-11-13 验证）：V200 治理把 ecos_ontology 主表并入 ecos_ontology_domain，
        // 本路径的 insert/find 均 no-op ⇒ ont 恒为 null。此前直接 ont.getId() 抛 NPE，
        // 被兜底成 500「服务内部错误」，用户看到的是"服务器坏了"而非"此面已停用"。
        // 现改为显式 409 + 指向权威域源，禁假成功也禁伪装成内部故障。
        if (ont == null) {
            return ApiResponse.error(409,
                    "本体主表已在 V200 schema 治理中并入域表，本路径不再承载创建；"
                            + "请改用权威域源 /api/v1/ontology/domains");
        }
        log.info("Ontology created: {} [{}]", ont.getId(), ont.getCode());
        return ApiResponse.success(ont);
    }

    /** 更新本体 —— 接收 {@code OntologySaveDTO}（name/description/status）。 */
    @PutMapping("/{id}")
    public ApiResponse<OntologyVO> updateOntology(
            @PathVariable String id,
            @RequestBody OntologySaveDTO dto) {
        return ontologyService.updateOntology(id, dto)
            .map(ApiResponse::success)
            .orElseGet(() -> ApiResponse.error(409,
                "本体主表已在 V200 schema 治理中并入域表，本路径不再承载更新；"
                    + "请改用权威域源 /api/v1/ontology/domains"));
    }

    /** 删除本体（逻辑删除，Wave B-3 T17）。OW-009：旧面停用统一 409（此前误报 404）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<String> deleteOntology(@PathVariable String id) {
        if (ontologyService.deleteOntology(id)) {
            return ApiResponse.success("本体 " + id + " 已删除");
        }
        return ApiResponse.error(409,
            "本体主表已在 V200 schema 治理中并入域表，本路径不再承载删除；"
                + "请改用权威域源 /api/v1/ontology/domains");
    }

    /** 列出指定本体的关系（保留旧语义 — 走 Map 路径,未来 T16-2 强类型化）。 */
    @GetMapping("/{ontologyId}/relationships")
    public ApiResponse<List<java.util.Map<String, Object>>> listRelationshipsByOntology(
            @PathVariable String ontologyId) {
        return ApiResponse.success(ontologyService.listRelationshipsByOntology(ontologyId));
    }

    // ═══════════════ 实体 CRUD ═══════════════════

    /** 列出本体的实体 — 强类型版本。 */
    @GetMapping("/{ontologyId}/entities")
    public ApiResponse<List<OntologyEntityVO>> listEntities(@PathVariable String ontologyId) {
        return ApiResponse.success(ontologyService.listEntitiesVO(ontologyId));
    }

    /** 创建实体（在本体下） — 接收 {@code OntologyEntitySaveDTO}。 */
    @PostMapping("/{ontologyId}/entities")
    public ApiResponse<OntologyEntityVO> createEntity(
            @PathVariable String ontologyId,
            @RequestBody OntologyEntitySaveDTO dto) {
        OntologyEntityVO ent = ontologyService.createEntity(ontologyId, dto);
        log.info("Ontology entity created via DB: {} [{}]", ent.getId(), ent.getCode());
        return ApiResponse.success(ent);
    }

    /** 更新实体 — 接收 {@code OntologyEntitySaveDTO}；(不存在 → 404)。OW-001：校验实体归属路径 ontologyId。 */
    @PutMapping("/{ontologyId}/entities/{entityId}")
    public ApiResponse<OntologyEntityVO> updateEntity(
            @PathVariable String ontologyId,
            @PathVariable String entityId,
            @RequestBody OntologyEntitySaveDTO dto) {
        try {
            return ontologyService.updateEntityOwned(ontologyId, entityId, dto)
                .map(ApiResponse::success)
                .orElseGet(() -> ApiResponse.notFound("实体 " + entityId + " 不存在"));
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        }
    }

    /** 删除实体（级联清理属性/关系/动作 — 逻辑删除 Wave B-3 T17）。OW-001：校验归属。 */
    @DeleteMapping("/{ontologyId}/entities/{entityId}")
    public ApiResponse<String> deleteEntity(
            @PathVariable String ontologyId,
            @PathVariable String entityId) {
        try {
            if (ontologyService.deleteEntityOwned(ontologyId, entityId)) {
                return ApiResponse.success("实体 " + entityId + " 已删除");
            }
            return ApiResponse.notFound("实体 " + entityId + " 不存在");
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        }
    }

    /**
     * OW-001：归属校验异常 → 403（资源不可访问）/ 404（资源不存在）。
     * <p>不暴露「资源存在但不属于你」与「资源不存在」的细分差异以外的信息——
     * 二者都用同族错误码，避免枚举探测。</p>
     */
    private <T> ApiResponse<T> mapOwnershipError(OntologyService.OwnershipViolationException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.startsWith("ONT-001")) {
            return ApiResponse.notFound(msg);
        }
        return ApiResponse.error(403, msg);
    }

    // ═══════════════ 属性 CRUD ═══════════════════

    /** 列出实体的属性 — 强类型版本。 */
    @GetMapping("/entities/{entityId}/properties")
    public ApiResponse<List<OntologyPropertyVO>> listProperties(@PathVariable String entityId) {
        return ApiResponse.success(ontologyService.listPropertiesVO(entityId));
    }

    /** 创建属性 — 接收 {@code OntologyPropertySaveDTO}。 */
    @PostMapping("/entities/{entityId}/properties")
    public ApiResponse<OntologyPropertyVO> createProperty(
            @PathVariable String entityId,
            @RequestBody OntologyPropertySaveDTO dto) {
        OntologyPropertyVO prop = ontologyService.createProperty(entityId, dto);
        log.info("Property created via DB: {} for entity {}", prop.getId(), entityId);
        return ApiResponse.success(prop);
    }

    /** 更新属性 — 接收 {@code OntologyPropertySaveDTO}。OW-001：校验属性归属路径 entityId。 */
    @PutMapping("/entities/{entityId}/properties/{propId}")
    public ApiResponse<OntologyPropertyVO> updateProperty(
            @PathVariable String entityId,
            @PathVariable String propId,
            @RequestBody OntologyPropertySaveDTO dto) {
        try {
            OntologyPropertyVO vo = ontologyService.updatePropertyOwned(entityId, propId, dto);
            if (vo == null) {
                return ApiResponse.notFound("属性 " + propId + " 不存在");
            }
            return ApiResponse.success(vo);
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        }
    }

    /** 删除属性（逻辑删除，Wave B-3 T17）。OW-001：校验属性归属路径 entityId。 */
    @DeleteMapping("/entities/{entityId}/properties/{propId}")
    public ApiResponse<String> deleteProperty(
            @PathVariable String entityId,
            @PathVariable String propId) {
        try {
            if (ontologyService.deletePropertyOwned(entityId, propId)) {
                return ApiResponse.success("属性 " + propId + " 已删除");
            }
            return ApiResponse.notFound("属性 " + propId + " 不存在");
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        }
    }

    // ═══════════════ 关系 CRUD ═══════════════════

    /** 列出实体的关系（作为 source 或 target） — 强类型版本。 */
    @GetMapping("/entities/{entityId}/relationships")
    public ApiResponse<List<OntologyRelationshipVO>> listEntityRelationships(@PathVariable String entityId) {
        return ApiResponse.success(ontologyService.listEntityRelationshipsVO(entityId));
    }

    /** 列出全部关系 — 强类型版本。 */
    @GetMapping("/relationships")
    public ApiResponse<List<OntologyRelationshipVO>> listAllRelationships() {
        return ApiResponse.success(ontologyService.listAllRelationshipsVO());
    }

    /** 创建关系 — 接收 {@code OntologyRelationshipSaveDTO}（source 由 path 传入）。OW-001/004：同本体校验 + 类型闭集。 */
    @PostMapping("/entities/{entityId}/relationships")
    public ApiResponse<OntologyRelationshipVO> createRelationship(
            @PathVariable String entityId,
            @RequestBody OntologyRelationshipSaveDTO dto) {
        try {
            OntologyRelationshipVO rel = ontologyService.createRelationship(entityId, dto);
            log.info("Relationship created via DB: {} {}→{}", rel.getId(), entityId, rel.getTargetEntityId());
            return ApiResponse.success(rel);
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        } catch (IllegalArgumentException e) {
            return ApiResponse.badRequest(e.getMessage());
        }
    }

    /** 删除关系（逻辑删除，Wave B-3 T17）。OW-001：校验关系涉及路径 entityId。 */
    @DeleteMapping("/entities/{entityId}/relationships/{relId}")
    public ApiResponse<String> deleteRelationship(
            @PathVariable String entityId,
            @PathVariable String relId) {
        try {
            if (ontologyService.deleteRelationshipOwned(entityId, relId)) {
                return ApiResponse.success("关系 " + relId + " 已删除");
            }
            return ApiResponse.notFound("关系 " + relId + " 不存在");
        } catch (OntologyService.OwnershipViolationException e) {
            return mapOwnershipError(e);
        }
    }

    // ═══════════════ Entity 详情 & 依赖分析 ═══════════════════

    /** 实体详情（主实体 + 嵌套属性/关系） — 强类型版本。 */
    @GetMapping("/entities/{entityId}")
    public ApiResponse<OntologyEntityDetailVO> getEntityDetail(@PathVariable String entityId) {
        OntologyEntityDetailVO detail = ontologyService.getEntityDetailVO(entityId);
        if (detail == null) {
            return ApiResponse.notFound("ONT-001: Entity '" + entityId + "' not found");
        }
        return ApiResponse.success(detail);
    }

    /** 实体依赖分析（关联实体 + 级联删除影响） — 强类型版本。 */
    @GetMapping("/entities/{entityId}/dependencies")
    public ApiResponse<OntologyEntityDependenciesVO> getEntityDependencies(@PathVariable String entityId) {
        return ApiResponse.success(ontologyService.getEntityDependenciesVO(entityId));
    }

    /**
     * OW-010：实体归属双列（domain_id / domain）一致性检查（只读治理端点）。
     * <p>返回不一致行（期望域码 vs 实际 domain 列），V386 迁移脚本负责修复存量。</p>
     */
    @GetMapping("/entities/domain-consistency")
    public ApiResponse<java.util.List<java.util.Map<String, Object>>> checkDomainConsistency(
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return ApiResponse.success(ontologyService.findDomainInconsistencies(limit));
    }

    // ═══════════════ Domain-scoped Entity ═══════════════════

    /**
     * 列出指定 domain 下的实体（D136）。
     * <p>path 参数是 <b>domainCode</b>，此前被误当 ontologyId 传给 {@code listEntitiesVO}，
     * 结果只按 {@code ontology_id = '<域码>'} 过滤（正常实体全查不到）。现按域解析 domain_id 关联；
     * 域不存在 → 404（不再静默返回空数组）。
     */
    @GetMapping("/domains/{domainCode}/entities")
    public ApiResponse<List<OntologyEntityVO>> listEntitiesByDomain(@PathVariable String domainCode) {
        return ontologyService.listEntitiesByDomainVO(domainCode)
            .map(ApiResponse::success)
            .orElseGet(() -> ApiResponse.notFound("ONT-008: Domain '" + domainCode + "' not found"));
    }

    /**
     * 在指定 domain 下创建实体（D136）。
     * <p>此前 domainCode 被写进 {@code ontology_id}（{@code domain_id} 留空），用"按域查询"查不到；
     * 现在 {@code domain_id} 落域主键。域不存在 → 404。
     */
    @PostMapping("/domains/{domainCode}/entities")
    public ApiResponse<OntologyEntityVO> createEntityInDomain(
            @PathVariable String domainCode,
            @RequestBody OntologyEntitySaveDTO dto) {
        return ontologyService.createEntityInDomain(domainCode, dto)
            .map(ent -> {
                log.info("Entity created in domain {}: [{}]", domainCode, ent.getCode());
                return ApiResponse.success(ent);
            })
            .orElseGet(() -> ApiResponse.notFound("ONT-008: Domain '" + domainCode + "' not found"));
    }
}
