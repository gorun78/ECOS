package com.chinacreator.gzcm.workspace.scenario;

/**
 * 场景沙盘布局保存 DTO — React Flow 画布序列化入参（PMO-60 v2.0 P1）。
 */
public class SandboxSaveDTO {

    /** 节点列表（React Flow nodes 数组） */
    private Object nodes;

    /** 边列表（React Flow edges 数组） */
    private Object edges;

    /** 视口状态（{x, y, zoom}） */
    private Object viewport;

    /** 乐观锁：客户端当前持有的版本号（0 = 首次保存） */
    private Integer expectedVersion;

    /** 运行模式（可选；缺省 FORMAL，用于写入口白名单断言）。 */
    private String runMode;

    /**
     * T-3.3（2026-12-01）：客户端所基于的蓝图版本（场景 definition_version）。
     * 非空时保存前与场景主表当前版本比对，不一致 ⇒ 409 blueprint_version_conflict；
     * null 表示不校验（兼容旧客户端）。
     */
    private String expectedBlueprintVersion;

    public Object getNodes() { return nodes; }
    public void setNodes(Object nodes) { this.nodes = nodes; }
    public Object getEdges() { return edges; }
    public void setEdges(Object edges) { this.edges = edges; }
    public Object getViewport() { return viewport; }
    public void setViewport(Object viewport) { this.viewport = viewport; }
    public Integer getExpectedVersion() { return expectedVersion; }
    public void setExpectedVersion(Integer expectedVersion) { this.expectedVersion = expectedVersion; }
    public String getRunMode() { return runMode; }
    public void setRunMode(String runMode) { this.runMode = runMode; }
    public String getExpectedBlueprintVersion() { return expectedBlueprintVersion; }
    public void setExpectedBlueprintVersion(String expectedBlueprintVersion) {
        this.expectedBlueprintVersion = expectedBlueprintVersion;
    }
}
