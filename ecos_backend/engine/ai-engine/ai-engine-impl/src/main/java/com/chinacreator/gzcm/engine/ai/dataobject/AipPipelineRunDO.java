package com.chinacreator.gzcm.engine.ai.dataobject;

import java.time.LocalDateTime;

/**
 * V389 {@code ecos_ai.ecos_aip_pipeline_run} 运行头 DO（P0-01 收敛：内存 Map → 持久化事实源）。
 *
 * <p>一次 run 固定 {@code pipeline_id + definition_version + definition_hash + tenant_id +
 * triggered_by + input_snapshot}；运行期间不读取被编辑覆盖的新定义（快照列即依据）。</p>
 *
 * <p>状态机（应用侧强约束，终态不可逆）：QUEUED → RUNNING → SUCCEEDED | FAILED |
 * CANCEL_REQUESTED → CANCELLED | TIMED_OUT；RUNNING ↔ PENDING_APPROVAL（审批挂起/恢复），
 * PENDING_APPROVAL → REJECTED。如需重试则创建新 Run（不复用终态行）。</p>
 */
public class AipPipelineRunDO {

    private String id;
    private String tenantId;
    private String pipelineId;
    private String pipelineName;
    private String status;
    private String definitionVersion;
    private String definitionHash;
    private String definitionSnapshot;
    private String inputSnapshot;
    private String idempotencyKey;
    private String triggeredBy;
    private String traceId;
    private String executorMode;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime cancelRequestedAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String createBy;
    private String updateBy;
    private Integer isDeleted;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }

    public String getPipelineId() { return pipelineId; }
    public void setPipelineId(String pipelineId) { this.pipelineId = pipelineId; }

    public String getPipelineName() { return pipelineName; }
    public void setPipelineName(String pipelineName) { this.pipelineName = pipelineName; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getDefinitionVersion() { return definitionVersion; }
    public void setDefinitionVersion(String definitionVersion) { this.definitionVersion = definitionVersion; }

    public String getDefinitionHash() { return definitionHash; }
    public void setDefinitionHash(String definitionHash) { this.definitionHash = definitionHash; }

    public String getDefinitionSnapshot() { return definitionSnapshot; }
    public void setDefinitionSnapshot(String definitionSnapshot) { this.definitionSnapshot = definitionSnapshot; }

    public String getInputSnapshot() { return inputSnapshot; }
    public void setInputSnapshot(String inputSnapshot) { this.inputSnapshot = inputSnapshot; }

    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }

    public String getTriggeredBy() { return triggeredBy; }
    public void setTriggeredBy(String triggeredBy) { this.triggeredBy = triggeredBy; }

    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }

    public String getExecutorMode() { return executorMode; }
    public void setExecutorMode(String executorMode) { this.executorMode = executorMode; }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public LocalDateTime getCancelRequestedAt() { return cancelRequestedAt; }
    public void setCancelRequestedAt(LocalDateTime cancelRequestedAt) { this.cancelRequestedAt = cancelRequestedAt; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }

    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }

    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }

    public String getCreateBy() { return createBy; }
    public void setCreateBy(String createBy) { this.createBy = createBy; }

    public String getUpdateBy() { return updateBy; }
    public void setUpdateBy(String updateBy) { this.updateBy = updateBy; }

    public Integer getIsDeleted() { return isDeleted; }
    public void setIsDeleted(Integer isDeleted) { this.isDeleted = isDeleted; }
}
