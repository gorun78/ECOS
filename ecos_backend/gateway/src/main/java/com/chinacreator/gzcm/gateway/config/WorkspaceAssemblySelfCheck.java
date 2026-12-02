package com.chinacreator.gzcm.gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

/**
 * workspace 装配启动自检（T-3.8 验收 A1，2026-12-01）。
 *
 * <p>启动即断言：</p>
 * <ul>
 *   <li>workspace 权威 Bean 必须已装配（QueryHistoryService + 从 scenario 包抽查的
 *       WorkspaceDataDao）—— 白名单写错/漏包时立即暴露，而不是运行期 404；</li>
 *   <li>workspace.controller 的类必须<b>不</b>在容器中（同名冲突防线仍生效）。</li>
 * </ul>
 *
 * <p>失败策略：抛 IllegalStateException 让启动失败（显式优于带病运行）。</p>
 *
 * @license Apache-2.0
 */
@Component
public class WorkspaceAssemblySelfCheck implements ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceAssemblySelfCheck.class);

    @Override
    public void setApplicationContext(ApplicationContext ctx) throws BeansException {
        assertPresent(ctx, "com.chinacreator.gzcm.workspace.QueryHistoryService");
        assertPresent(ctx, "com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao");
        assertAbsent(ctx, "workspace.controller");
        log.info("[T-3.8] workspace 装配自检通过：权威 Bean 在场，controller/twin 未装配");
    }

    private void assertPresent(ApplicationContext ctx, String className) {
        try {
            Class<?> clazz = Class.forName(className);
            Object bean = ctx.getBean(clazz);
            if (bean == null) {
                throw new IllegalStateException("T-3.8 自检失败：workspace Bean 未装配: " + className);
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("T-3.8 自检失败：workspace 类不存在（依赖缺失）: " + className, e);
        } catch (BeansException e) {
            throw new IllegalStateException("T-3.8 自检失败：workspace Bean 未装配: " + className, e);
        }
    }

    private void assertAbsent(ApplicationContext ctx, String packageSegment) {
        String[] names = ctx.getBeanDefinitionNames();
        for (String name : names) {
            Class<?> type;
            try {
                type = ctx.getType(name);
            } catch (BeansException e) {
                continue;
            }
            if (type != null && type.getName().startsWith("com.chinacreator.gzcm.workspace." + packageSegment)) {
                throw new IllegalStateException("T-3.8 自检失败：workspace." + packageSegment
                        + " 类被误装配: " + type.getName());
            }
        }
    }
}
