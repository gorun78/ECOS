package com.chinacreator.gzcm.gateway.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;

/**
 * workspace 显式装配（T-3.8，2026-12-01；REQ-B6「包名变更不影响启动」）。
 *
 * <p><b>背景</b>：历史上 gateway 的 {@code @ComponentScan(basePackages=...)} 直接写
 * {@code "com.chinacreator.gzcm.workspace"} 整包，再用 excludeFilters 逐个排除
 * {@code workspace.controller} / {@code workspace.twin}（同名 Bean 冲突的止血产物）。
 * 后果：workspace 新增任意子包都<b>自动</b>进入 gateway 装配面；一旦包名/结构变更，
 * gateway 启动即失败，且冲突面靠逐包排除维护、极易漏。</p>
 *
 * <p><b>现形态</b>：workspace 装配面收敛到本类一处 —— 只扫描下面显式列出的子包。
 * 根包里仅 {@code QueryHistoryService}（@Service）有效 Bean，用 ASSIGNABLE_TYPE 精确登记，
 * 不用包路径（避免递归带上全部子包）。新增子包默认<b>不</b>进 gateway；确需进入时只改本清单。
 * 包名整体变更时，gateway 主应用不再引用 workspace 包名，只需同步改本类一处。</p>
 *
 * <p><b>等价性</b>：白名单 = 原「整包扫描 − controller − twin」的实测生效集
 * （2026-12-01 按 workspace-impl 子包枚举核对）。</p>
 *
 * <p><b>启动自检</b>：{@link WorkspaceAssemblySelfCheck} 启动断言权威 Bean 已装配、
 * controller/twin 未装配（T-3.8 验收 A1）。</p>
 *
 * @license Apache-2.0
 */
@Configuration
@ComponentScan(
        basePackages = {
                "com.chinacreator.gzcm.workspace.analysis",
                "com.chinacreator.gzcm.workspace.audit",
                "com.chinacreator.gzcm.workspace.backtest",
                "com.chinacreator.gzcm.workspace.blueprint",
                "com.chinacreator.gzcm.workspace.caliber",
                "com.chinacreator.gzcm.workspace.config",
                "com.chinacreator.gzcm.workspace.dao",
                "com.chinacreator.gzcm.workspace.definition",
                "com.chinacreator.gzcm.workspace.dto",
                "com.chinacreator.gzcm.workspace.exception",
                "com.chinacreator.gzcm.workspace.forecast",
                "com.chinacreator.gzcm.workspace.knowledge",
                "com.chinacreator.gzcm.workspace.mapper",
                "com.chinacreator.gzcm.workspace.object",
                "com.chinacreator.gzcm.workspace.period",
                "com.chinacreator.gzcm.workspace.repository",
                "com.chinacreator.gzcm.workspace.scenario",
                "com.chinacreator.gzcm.workspace.security",
                "com.chinacreator.gzcm.workspace.service",
                "com.chinacreator.gzcm.workspace.trace",
                "com.chinacreator.gzcm.workspace.workbook",
        },
        // 兜底：null 之外的子包若被误加进白名单父路径，controller/twin 也永不装配（同名冲突防线）
        excludeFilters = {
                @ComponentScan.Filter(type = FilterType.REGEX,
                        pattern = "com\\.chinacreator\\.gzcm\\.workspace\\.controller\\..*"),
                @ComponentScan.Filter(type = FilterType.REGEX,
                        pattern = "com\\.chinacreator\\.gzcm\\.workspace\\.twin\\..*"),
        })
@Import(com.chinacreator.gzcm.workspace.QueryHistoryService.class)
public class WorkspaceAssemblyConfig {
}
