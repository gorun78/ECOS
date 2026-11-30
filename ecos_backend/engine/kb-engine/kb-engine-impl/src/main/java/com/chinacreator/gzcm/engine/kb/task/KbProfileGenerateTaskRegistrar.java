package com.chinacreator.gzcm.engine.kb.task;

import com.chinacreator.gzcm.runtime.core.task.service.ITaskManagementService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 画像生成任务注册器 —— 把 {@code KB_PROFILE_GENERATE} 的 parser/executor 注册进
 * runtime-task（<b>E5 修复，2026-11-28</b>，形态对齐 {@code KbDocIngestTaskRegistrar}）。
 *
 * <p><b>修的是哪一段</b>：{@code KbProfileController#generate} 一直 {@code submitTask}
 * 派发该类型，但此前**只有派发腿、没有执行腿**——任务落库恒 PENDING，
 * 调用方拿到 202 后再也听不到结果。本类补齐注册后闭环：
 * submit → parse → execute → 画像 DRAFT 落库。</p>
 */
@Component
public class KbProfileGenerateTaskRegistrar {

    private static final Logger log = LoggerFactory.getLogger(KbProfileGenerateTaskRegistrar.class);

    private final ITaskManagementService taskManagementService;
    private final KbProfileGenerateTaskExecutor executor;
    private final KbProfileGenerateTaskParser parser;

    public KbProfileGenerateTaskRegistrar(ITaskManagementService taskManagementService,
                                          KbProfileGenerateTaskExecutor executor,
                                          KbProfileGenerateTaskParser parser) {
        this.taskManagementService = taskManagementService;
        this.executor = executor;
        this.parser = parser;
    }

    @PostConstruct
    public void register() {
        taskManagementService.registerExecutor(KbProfileGenerateTaskParser.TASK_TYPE, executor);
        taskManagementService.registerParser(KbProfileGenerateTaskParser.TASK_TYPE, parser);
        log.info("{} runtime-task registered: executorType={}, parserType={}",
                KbProfileGenerateTaskParser.TASK_TYPE,
                KbProfileGenerateTaskParser.TASK_TYPE, KbProfileGenerateTaskParser.TASK_TYPE);
    }
}
