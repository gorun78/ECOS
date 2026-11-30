package com.chinacreator.gzcm.engine.kb.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.security.caller.CallerCredentialSource;
import com.chinacreator.gzcm.engine.kb.KnowledgeSettingsService;
import com.chinacreator.gzcm.engine.kb.dao.KbOntologySnapshotDao;
import com.chinacreator.gzcm.engine.kb.dto.ExtractCandidateVO;
import com.chinacreator.gzcm.engine.kb.dto.ExtractFileVO;
import com.chinacreator.gzcm.engine.kb.dto.ExtractionApproveResultVO;
import com.chinacreator.gzcm.engine.kb.dto.ExtractionPromoteRequest;
import com.chinacreator.gzcm.engine.kb.dto.ExtractionPromoteResultVO;
import com.chinacreator.gzcm.engine.kb.service.KnowledgeExtractionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识抽取控制器 — 文档上传、状态查询、审核（通过/驳回）。
 *
 * @author ECOS KB Engine Team
 * @since 2026-08-08, 2026-09-02 (Wave-2C)
 * @group EXTRACT
 */
@RestController
@RequestMapping("/api/v1/knowledge/extract")
public class ExtractionController {

    private static final Logger log = LoggerFactory.getLogger(ExtractionController.class);

    /** 临时文件上传开关配置键（引擎配置 → 知识抽取）。 */
    private static final String KEY_ALLOW_DIRECT_UPLOAD = "extract.allow_direct_upload";

    private final KnowledgeExtractionService extractionService;

    private final KnowledgeSettingsService settingsService;

    /** 快照落库 DAO（E57：知识侧自有表，写自己的 schema，不跨写本体表）。 */
    private final KbOntologySnapshotDao snapshotDao;

    /** 引擎间 REST（读本体版本详情；凭据经 CallerCredentialSource 透传）。 */
    private final RestTemplate restTemplate;

    /** 本体引擎内网基址（默认同 JVM 的 gateway/api/v1）。 */
    private final String ontologyEngineBase;

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * 本体快照重建（E57，2026-11-28 DIKCW 界面演练实证）。
     *
     * <p>此前 {@code ecos_kb_ontology_snapshot} 只由 Kafka「本体发布事件」写入，
     * 而本体工作台没有发布入口 ⇒ 纯界面路径上快照恒为空，契约驱动实例抽取
     * 因 {@code NO_SNAPSHOT} 恒 0 实例、K 层链路不可达。</p>
     *
     * <p>本端点由<b>知识侧主动读本体</b>（不跨写本体表）重建快照：
     * 取本体最新已发布版本详情 → 解析 {@code snapshot.entities/relations} 的 code →
     * 写本引擎自己的 {@code ecos_kb_ontology_snapshot}。写语义按「快照=知识侧派生投影」。</p>
     */
    @PostMapping("/ontology-snapshot/rebuild")
    public ApiResponse<Map<String, Object>> rebuildOntologySnapshot(@RequestBody(required = false) Map<String, Object> body) {
        String ontologyId = body == null ? null : String.valueOf(body.getOrDefault("ontologyId", ""));
        if (ontologyId == null || ontologyId.isBlank()) {
            return ApiResponse.badRequest("ontologyId 必填");
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            CallerCredentialSource.applyTo(headers);

            // 1) 版本列表 → 取最新 Published（列表项含 id/versionNo/status）
            String listUrl = ontologyEngineBase + "/ecos/ontologies/" + ontologyId + "/versions";
            ResponseEntity<Map> listResp = restTemplate.exchange(listUrl, HttpMethod.GET,
                    new HttpEntity<>(headers), Map.class);
            Map<?, ?> listBody = listResp.getBody();
            List<?> versions = listBody != null && listBody.get("data") instanceof List<?> l ? l : List.of();
            Map<?, ?> published = null;
            for (Object item : versions) {
                if (item instanceof Map<?, ?> m && "Published".equalsIgnoreCase(String.valueOf(m.get("status")))) {
                    published = m;
                    break;
                }
            }
            if (published == null) {
                return ApiResponse.badRequest("本体 " + ontologyId + " 无已发布版本，无法重建快照（请先发布本体版本）");
            }
            String versionKey = String.valueOf(published.get("id"));      // 详查按 id（versionNo 会 404，E58）
            String versionNo = String.valueOf(published.get("versionNo"));

            // 2) 版本详情（含 snapshot.entities/relations）
            String detailUrl = ontologyEngineBase + "/ecos/ontologies/" + ontologyId + "/versions/" + versionKey;
            ResponseEntity<Map> detailResp = restTemplate.exchange(detailUrl, HttpMethod.GET,
                    new HttpEntity<>(headers), Map.class);
            Map<?, ?> detailBody = detailResp.getBody();
            Map<?, ?> detail = detailBody != null && detailBody.get("data") instanceof Map<?, ?> d ? d : Map.of();
            Map<?, ?> snapshot = detail.get("snapshot") instanceof Map<?, ?> s ? s : Map.of();

            List<String> entityCodes = new ArrayList<>();
            if (snapshot.get("entities") instanceof List<?> ents) {
                for (Object e : ents) {
                    if (e instanceof Map<?, ?> em && em.get("code") != null) {
                        entityCodes.add(String.valueOf(em.get("code")));
                    }
                }
            }
            List<String> relationCodes = new ArrayList<>();
            if (snapshot.get("relations") instanceof List<?> rels) {
                for (Object r : rels) {
                    if (r instanceof Map<?, ?> rm && rm.get("code") != null) {
                        relationCodes.add(String.valueOf(rm.get("code")));
                    }
                }
            }
            if (entityCodes.isEmpty()) {
                return ApiResponse.badRequest("本体 " + ontologyId + "@" + versionNo
                        + " 的版本快照中没有实体（entities 为空），无法重建");
            }

            // 3) 写本引擎快照表（schema_hash = 实体/关系清单 JSON 的 SHA-256；禁 Map.toString 不稳定串）
            String entitiesJson = MAPPER.writeValueAsString(entityCodes);
            String relsJson = MAPPER.writeValueAsString(relationCodes);
            String hash = sha256Hex(entitiesJson + "|" + relsJson);
            int affected = snapshotDao.upsertSnapshot(ontologyId, versionNo, entitiesJson, relsJson, hash, "kb-snapshot-rebuild");

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ontologyId", ontologyId);
            out.put("versionNo", versionNo);
            out.put("versionId", versionKey);
            out.put("entityCount", entityCodes.size());
            out.put("relationCount", relationCodes.size());
            out.put("schemaHash", hash);
            out.put("affected", affected);
            out.put("entityCodes", entityCodes);
            log.info("本体快照重建完成 ontology={} version={} entities={} relations={} affected={}",
                    ontologyId, versionNo, entityCodes.size(), relationCodes.size(), affected);
            return ApiResponse.success(out);
        } catch (Exception e) {
            log.error("本体快照重建失败 ontology={}: {}", ontologyId, e.getMessage(), e);
            return ApiResponse.badRequest("快照重建失败: " + e.getMessage());
        }
    }

    private static String sha256Hex(String text) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public ExtractionController(KnowledgeExtractionService extractionService,
                                KnowledgeSettingsService settingsService,
                                KbOntologySnapshotDao snapshotDao,
                                RestTemplate restTemplate,
                                @Value("${kb.ontology-engine-base:http://127.0.0.1:8080/api/v1}") String ontologyEngineBase) {
        this.extractionService = extractionService;
        this.settingsService = settingsService;
        this.snapshotDao = snapshotDao;
        this.restTemplate = restTemplate;
        this.ontologyEngineBase = ontologyEngineBase;
    }

    /**
     * 上传文档，启动抽取管道。
     *
     * <p>K1 gate：开关 {@code extract.allow_direct_upload} 关闭时直接 400 拒绝，
     * 非结构化快路径默认走 DW 层登记通道，不走临时文件直传。</p>
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> upload(@RequestParam("file") MultipartFile file) {
        boolean allowed = "true".equalsIgnoreCase(settingsService.getSetting(KEY_ALLOW_DIRECT_UPLOAD));
        if (!allowed) {
            return ApiResponse.badRequest("临时文件上传未开启：请在引擎配置 → 知识抽取 中启用 allow_direct_upload");
        }
        try {
            Map<String, Object> result = extractionService.upload(file);
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("上传失败: {}", e.getMessage(), e);
            return ApiResponse.badRequest("上传失败: " + e.getMessage());
        }
    }

    /**
     * 抽取任务列表（分页）。
     */
    @GetMapping("/tasks")
    public ApiResponse<List<Map<String, Object>>> listTasks(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize) {
        try {
            List<Map<String, Object>> tasks = extractionService.listTasks(page, pageSize);
            return ApiResponse.success(tasks);
        } catch (Exception e) {
            log.error("查询任务列表失败: {}", e.getMessage(), e);
            return ApiResponse.badRequest("查询失败: " + e.getMessage());
        }
    }

    /**
     * 单个任务详情。
     */
    @GetMapping("/tasks/{id}")
    public ApiResponse<Map<String, Object>> getTask(@PathVariable String id) {
        try {
            Map<String, Object> task = extractionService.getTask(id);
            return ApiResponse.success(task);
        } catch (Exception e) {
            log.error("查询任务失败: id={}, {}", id, e.getMessage());
            return ApiResponse.notFound("任务不存在: " + id);
        }
    }

    /**
     * 待审核抽取文件列表（B5-2 / D6，前端 review Tab）— 真实表 extraction_drafts，分页 + 状态过滤。
     */
    @GetMapping("/files")
    public ApiResponse<List<ExtractFileVO>> listFiles(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        try {
            List<ExtractFileVO> files = extractionService.listExtractFiles(status, pageNum, pageSize);
            return ApiResponse.success(files);
        } catch (Exception e) {
            log.error("查询待审核文件列表失败: {}", e.getMessage(), e);
            return ApiResponse.badRequest("查询失败: " + e.getMessage());
        }
    }

    /**
     * 抽取候选清单（B5-2 / D6，前端 review Tab）— 展开 extraction_drafts 三类抽取 JSON。
     */
    @GetMapping("/candidates/{fileId}")
    public ApiResponse<Map<String, List<ExtractCandidateVO>>> listCandidates(@PathVariable String fileId) {
        try {
            Map<String, List<ExtractCandidateVO>> payload = new java.util.LinkedHashMap<>();
            payload.put("candidates", extractionService.listCandidates(fileId));
            return ApiResponse.success(payload);
        } catch (Exception e) {
            log.error("查询抽取候选失败: fileId={}, {}", fileId, e.getMessage(), e);
            return ApiResponse.badRequest("查询失败: " + e.getMessage());
        }
    }

    /**
     * 候选审核入图（方案 §5.3 新增端点）— 委托既有 {@code approve}，
     * 审核通过后候选写入 graph_node/graph_edge（复用 build 台账，不重复实现写入逻辑）。
     */
    @PostMapping("/candidates/{fileId}/approve")
    public ApiResponse<ExtractionApproveResultVO> approveCandidates(@PathVariable String fileId) {
        try {
            return ApiResponse.success(toApproveResult(extractionService.approve(fileId)));
        } catch (IllegalStateException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("候选审核入图失败: fileId={}, {}", fileId, e.getMessage(), e);
            return ApiResponse.badRequest("审核失败: " + e.getMessage());
        }
    }

    /** 既有 approve 匿名结果为强类型 VO（保持接口出入参强类型，铁律 §后端规范）。 */
    private ExtractionApproveResultVO toApproveResult(Map<String, Object> raw) {
        ExtractionApproveResultVO vo = new ExtractionApproveResultVO();
        vo.setId(raw.get("id") == null ? null : String.valueOf(raw.get("id")));
        vo.setStatus(raw.get("status") == null ? null : String.valueOf(raw.get("status")));
        Object counts = raw.get("counts");
        if (counts instanceof Map<?, ?> countMap) {
            vo.setRules(intOf(countMap.get("rules")));
            vo.setEntities(intOf(countMap.get("entities")));
            vo.setLinks(intOf(countMap.get("links")));
        }
        Object rejected = raw.get("rejectedReasons");
        if (rejected instanceof List<?> list) {
            for (Object item : list) {
                vo.getRejectedReasons().add(String.valueOf(item));
            }
        }
        return vo;
    }

    private int intOf(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    /**
     * 审核通过 — 实体写Neo4j + 规则写compliance_rules + 实体链接本体。
     * Wave-2C: 返回结构化 ApprovalOutcome { status, counts, rejectedReasons }
     */
    @PostMapping("/{id}/approve")
    public ApiResponse<Map<String, Object>> approve(@PathVariable String id) {
        try {
            Map<String, Object> result = extractionService.approve(id);
            return ApiResponse.success(result);
        } catch (IllegalStateException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("审核通过失败: id={}, {}", id, e.getMessage());
            return ApiResponse.badRequest("审核失败: " + e.getMessage());
        }
    }

    /**
     * 审核驳回 — Wave-2C: 支持 reason 参数。
     * 请求体: { reason: "..." }, 可选。
     */
    @PostMapping("/{id}/reject")
    public ApiResponse<Map<String, Object>> reject(@PathVariable String id,
                                                    @RequestBody(required = false) Map<String, String> body) {
        try {
            String reason = body != null ? body.getOrDefault("reason", "no reason provided") : "no reason provided";
            Map<String, Object> result = extractionService.reject(id, reason);
            return ApiResponse.success(result);
        } catch (IllegalStateException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("驳回失败: id={}, {}", id, e.getMessage());
            return ApiResponse.badRequest("驳回失败: " + e.getMessage());
        }
    }

    /**
     * 抽取实体转候选本体（PMO-50 T5）— 审核面板选中实体 → ontology「本体变更提案」。
     *
     * <p>单实体失败不中止整批，失败明细见返回体 {@code failures}。</p>
     */
    @PostMapping("/promote-to-candidate")
    public ApiResponse<ExtractionPromoteResultVO> promoteToCandidate(@RequestBody ExtractionPromoteRequest request) {
        try {
            return ApiResponse.success(extractionService.promoteToCandidate(request));
        } catch (Exception e) {
            log.error("转候选本体失败: {}", e.getMessage(), e);
            return ApiResponse.badRequest("转候选本体失败: " + e.getMessage());
        }
    }
}
