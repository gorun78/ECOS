package com.chinacreator.gzcm.gateway.controller;

import com.chinacreator.gzcm.common.annotation.RequirePermission;
import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.event.KafkaTopics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 系统配置重置端点 — 独立 Controller。
 *
 * <p>注意: 与 SysConfigController（/api/v1/system/config）不同，
 * 本 Controller 的基路径为 /api/v1/sysconfig（无 "system" 层级）。
 * 前端 resetSysConfig 调用 PUT /api/v1/sysconfig/{key}/reset。
 * 两者共存，路由均由 VersionPrefixRewriteFilter 管理。
 *
 * <p>PUT /api/v1/sysconfig/{key}/reset
 *   重置配置项。D23 起：sys_config 无 default_value 列 ⇒ 无基线时如实 404（见方法注释）。
 *   成功响应: { configKey, resetValue, previousValue, updated }
 *
 * <p>H10-T2 审计锚点（PMO-74 铁律 §2.4-5 + §4）：审计一律经 runtime-event
 * {@code EventBusService} 发 {@code KafkaTopics.AUDIT}（{@code ecos.audit}），
 * 主体取 {@link SecurityContextHolder} 真实认证用户（JWT subject = userId）。
 * 原实现向 {@code sys_config_audit} 写 {@code operator='system'}，而该表在库中
 * 任何 schema 都不存在（{@code to_regclass} 实测 NULL），异常被 {@code log.debug}
 * 吞掉 ⇒ 配置重置实际零审计。事件总线不可用时降级为 WARN 留痕（不静默、不阻塞主流程）。
 */
@RestController
@RequestMapping("/api/v1/sysconfig")
public class SysConfigController {

    private static final Logger log = LoggerFactory.getLogger(SysConfigController.class);

    /** runtime-event 的 EventBusService；类名反射查找，gateway 编译期不硬依赖该模块。 */
    private static final String EVENTBUS_FQN = "com.chinacreator.gzcm.runtime.eventbus.EventBusService";

    /** 无认证主体时如实记 anonymous，不得伪造成 system/admin 等可信主体。 */
    static final String ANONYMOUS_OPERATOR = "anonymous";

    /**
     * T-1.5（2026-12-01）：配置读写改走 sysman 门面（SysConfigService，铁律 §2.5 / 配置单表分组）。
     * 用 {@link ObjectProvider} 容忍 sysman bean 在极简测试上下文中缺位（缺位即如实 503，不伪造成功）。
     */
    private final ObjectProvider<com.chinacreator.gzcm.sysman.config.service.impl.SysConfigService> sysConfigServiceProvider;
    private final ApplicationContext applicationContext;

    public SysConfigController(
            ObjectProvider<com.chinacreator.gzcm.sysman.config.service.impl.SysConfigService> sysConfigServiceProvider,
            ApplicationContext applicationContext) {
        this.sysConfigServiceProvider = sysConfigServiceProvider;
        this.applicationContext = applicationContext;
    }

    private com.chinacreator.gzcm.sysman.config.service.impl.SysConfigService sysConfigService() {
        return sysConfigServiceProvider == null ? null : sysConfigServiceProvider.getIfAvailable();
    }

    /**
     * PUT /api/v1/sysconfig/{key}/reset
     *
     * <p>D23（2026-11-13 验证）：原实现直查配置表时引用了库中不存在的默认值列，
     * 接口恒返 -1 并把 JDBC 异常原文塞进 message 给前端。
     *
     * <p><b>V351（2026-11-19）起列已补</b>：{@code V351__sys_config_default_value.sql}
     * 新增默认值列并按 seed 原值回填安全/全局 11 键默认基线
     * （差距分析 G-3「reset 恒 404」根因修复）。本方法据此恢复真实重置能力：
     * 有默认基线 ⇒ 回退到基线 + 发审计；键存在但无基线（引擎配置未回填）⇒ 如实 404 不伪造。
     *
     * <p>T-1.5（2026-12-01）：数据访问改走 sysman {@code SysConfigService#getByKey} 门面，
     * 本文件不再包含任何直连配置表的 SQL 文本。</p>
     */
    @RequirePermission(permission = "system:config:manage")
    @PutMapping("/{key}/reset")
    public ApiResponse<ResetResultVO> reset(@PathVariable String key) {
        try {
            // T-1.5（2026-12-01）：不再直连 sys_config 裸 SQL，改走 sysman 配置门面
            // （SysConfigService.getByKey，SELECT * 已含 default_value）。
            var service = sysConfigService();
            if (service == null) {
                // sysman 门面缺位 = 服务端未就绪，如实 503，不伪造重置
                return ApiResponse.internalError("配置门面不可用（sysman SysConfigService 未装配）");
            }
            Map<String, Object> row = service.getByKey(key);
            if (row == null) {
                return ApiResponse.notFound("配置项不存在: " + key);
            }

            Object previousVal = row.get("config_value");
            Object defaultVal = row.get("default_value");
            if (defaultVal == null) {
                // 键存在但未回填默认基线（引擎配置等尚未迁移默认值的组）⇒ 如实 404，不伪造重置
                return ApiResponse.notFound(
                        "配置项 " + key + " 未定义默认值基线，无法重置（当前值: " + previousVal + "）");
            }

            String resetValue = String.valueOf(defaultVal);
            service.updateValue(key, resetValue);

            String operator = resolveOperator();
            publishAuditEvent(buildAuditPayload(operator, key, previousVal, resetValue));

            return ApiResponse.success(new ResetResultVO(
                    key, resetValue, previousVal == null ? null : String.valueOf(previousVal), true));

        } catch (Exception e) {
            log.error("配置重置失败: key={}", key, e);
            // 不外泄 JDBC 异常原文：只回可读结论，原文进服务端日志
            return ApiResponse.internalError("配置重置失败，请稍后重试或凭追踪号联系管理员");
        }
    }

    /** 当前认证主体（JWT subject = userId）；未认证如实返回 anonymous。 */
    static String resolveOperator() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) return ANONYMOUS_OPERATOR;
            String name = auth.getName();
            if (name == null || name.isBlank() || "anonymousUser".equals(name)) return ANONYMOUS_OPERATOR;
            return name;
        } catch (Exception e) {
            log.debug("读取 SecurityContext 失败，审计主体退化为 anonymous: {}", e.getMessage());
            return ANONYMOUS_OPERATOR;
        }
    }

    static Map<String, Object> buildAuditPayload(String operator, String configKey,
                                                 Object oldValue, String newValue) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "sys_config_reset");
        payload.put("source", "gateway-sysconfig");
        payload.put("module", "gateway");
        payload.put("aggregateType", "sysConfig");
        payload.put("aggregateId", configKey);
        payload.put("operator", operator);
        payload.put("oldValue", oldValue == null ? "" : String.valueOf(oldValue));
        payload.put("newValue", newValue);
        payload.put("timestamp", System.currentTimeMillis());
        return payload;
    }

    /** @return 事件是否已交给事件总线 */
    boolean publishAuditEvent(Map<String, Object> payload) {
        Object bus = resolveEventBus();
        if (bus == null) {
            log.warn("[audit] EventBusService 不可用，审计事件未送达 {}: key={} operator={}",
                    KafkaTopics.AUDIT, payload.get("aggregateId"), payload.get("operator"));
            return false;
        }
        try {
            bus.getClass().getMethod("publish", String.class, Object.class)
                    .invoke(bus, KafkaTopics.AUDIT, payload);
            return true;
        } catch (Exception e) {
            log.warn("[audit] 审计事件发布失败（不阻塞主流程）: key={} operator={} {}",
                    payload.get("aggregateId"), payload.get("operator"), e.getMessage());
            return false;
        }
    }

    Object resolveEventBus() {
        try {
            Class<?> type = Class.forName(EVENTBUS_FQN);
            String[] names = applicationContext.getBeanNamesForType(type);
            if (names.length > 0) return applicationContext.getBean(names[0]);
        } catch (ClassNotFoundException e) {
            log.debug("[audit] runtime-event 不在 classpath，审计事件无法外发");
        } catch (Exception e) {
            log.debug("[audit] EventBusService bean 查找失败: {}", e.getMessage());
        }
        return null;
    }

    /** 重置回执（DI-2 #147EQ）：configKey / resetValue / previousValue / updated 四键，previousValue 可为 null。 */
    public record ResetResultVO(String configKey, String resetValue, String previousValue,
                                boolean updated) {
    }
}
