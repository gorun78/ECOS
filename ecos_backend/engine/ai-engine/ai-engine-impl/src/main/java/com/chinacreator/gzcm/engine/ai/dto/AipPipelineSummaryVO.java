package com.chinacreator.gzcm.engine.ai.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Pipeline 列表摘要：{@code id/name/description/status/createdAt/updatedAt[/templateRef]}（不含 steps）。
 *
 * <p>{@code templateRef} 为来源真相（{@code builtin/…} 前缀 = 内置模板实例化产生），
 * 2026-12-21 增补：前端「内置逻辑编排默认收起」分组需要该标记；缺省为 null 时不输出键
 * （NON_NULL），手工新建管线与旧客户端形态不变。</p>
 */
public record AipPipelineSummaryVO(
        String id,
        String name,
        String description,
        String status,
        String createdAt,
        String updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String templateRef) {
}
