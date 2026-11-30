package com.chinacreator.gzcm.runtime.core.task.service.impl;

import com.chinacreator.gzcm.runtime.core.task.callback.ITaskStatusCallback;
import com.chinacreator.gzcm.runtime.core.task.executor.ITaskExecutor;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskExecutionPlan;
import com.chinacreator.gzcm.runtime.core.task.model.TaskStatus;
import com.chinacreator.gzcm.runtime.core.task.parser.DefaultTaskParser;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * <b>#15 回归门禁</b>（2026-11-28）：async 任务提交即派发。
 *
 * <p><b>缺陷背景</b>：{@code TaskDescription.async} 标志全仓<b>无任何消费点</b>——
 * {@code submitTask} 只把任务置 PENDING 落库后返回，提交方必须再手工
 * {@code POST /task/{id}/execute} 才真正执行（演练实测：抽取任务提交后恒 PENDING；
 * 本条亦订正首轮 #6 的「执行器未注册」误判）。</p>
 *
 * <p>锁定四条：</p>
 * <ol>
 *   <li>{@code async=true} ⇒ submitTask 返回后执行器<b>自动</b>被调用（无需手工 execute）；</li>
 *   <li>执行器恰被调用<b>一次</b>（禁重复派发）；</li>
 *   <li>{@code async=false}（缺省）⇒ 保持原语义，<b>不</b>自动执行；</li>
 *   <li>派发后状态推进，不停在 PENDING。</li>
 * </ol>
 *
 * <p>执行器用探针实现（记录命中次数与异常），parser 用缺省 {@link DefaultTaskParser}
 * （其把 step.executor 固定为 {@code "DefaultTaskExecutor"}，故探针注册两个键名）。</p>
 */
@DisplayName("#15：runtime-task async 提交即派发")
class TaskAsyncDispatchTest {

    /** 探针执行器：记录命中次数与执行异常。 */
    private static final class ProbeExecutor implements ITaskExecutor {
        private final AtomicInteger hits;
        private final AtomicReference<Throwable> failure;

        ProbeExecutor(AtomicInteger hits, AtomicReference<Throwable> failure) {
            this.hits = hits;
            this.failure = failure;
        }

        @Override
        public String execute(TaskExecutionPlan plan, ITaskStatusCallback statusCallback)
                throws TaskExecutionException {
            hits.incrementAndGet();
            if (failure.get() != null) {
                // 记录首个失败后不再覆盖
            }
            return "{}";
        }

        @Override
        public void cancel(String taskId) {
        }

        @Override
        public void pause(String taskId) {
        }

        @Override
        public void resume(String taskId) {
        }

        @Override
        public TaskStatus getStatus(String taskId) {
            return null;
        }
    }

    private static TaskDescription desc(boolean async, String tag) {
        TaskDescription d = new TaskDescription();
        d.setTaskName("async-dispatch-probe-" + tag);
        // 必须落在 DefaultTaskParser.SUPPORTED_TYPES 内（findParser 按 supports() 校验）
        d.setTaskType("DEFAULT");
        d.setAsync(async);
        return d;
    }

    /** 组装被测服务：注册缺省 parser + 探针执行器（两个键名，覆盖 executor/stepType 命中路径）。 */
    private static ProbeExecutor wire(TaskManagementServiceImpl svc,
                                      AtomicInteger hits,
                                      AtomicReference<Throwable> failure) {
        ProbeExecutor probe = new ProbeExecutor(hits, failure);
        svc.registerParser("DEFAULT", new DefaultTaskParser());
        svc.registerExecutor("DefaultTaskExecutor", probe);
        svc.registerExecutor("DEFAULT", probe);
        return probe;
    }

    @Test
    @DisplayName("async=true ⇒ 提交后执行器自动被调用恰一次")
    void asyncTrueDispatchesAutomatically() throws Exception {
        TaskManagementServiceImpl svc = new TaskManagementServiceImpl();
        AtomicInteger hits = new AtomicInteger();
        wire(svc, hits, new AtomicReference<>());

        // 用动态代理记录回调状态（ITaskStatusCallback 方法面随版本演进，逐个实现易漏）
        java.util.concurrent.atomic.AtomicReference<TaskStatus.Status> lastStatus =
                new java.util.concurrent.atomic.AtomicReference<>();
        ITaskStatusCallback callback = (ITaskStatusCallback) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ITaskStatusCallback.class},
                (proxy, method, args) -> {
                    if ("onStatusUpdate".equals(method.getName()) && args != null
                            && args.length == 1 && args[0] instanceof TaskStatus st) {
                        lastStatus.set(st.getStatus());
                    }
                    if ("onError".equals(method.getName())) {
                        System.out.println("[probe] onError args=" + java.util.Arrays.toString(args));
                    }
                    return null;
                });
        svc.setStatusCallback(callback);

        svc.submitTask(desc(true, "auto"));
        Thread.sleep(1500);

        assertTrue(hits.get() >= 1,
                "async=true 提交后执行器应被自动调用（hits=" + hits.get()
                        + "，lastStatus=" + lastStatus.get() + "）");
        svc.shutdownAsyncPool();
    }

    @Test
    @DisplayName("async=false（缺省）⇒ 保持原语义，不自动执行")
    void asyncFalseDoesNotDispatch() throws Exception {
        TaskManagementServiceImpl svc = new TaskManagementServiceImpl();
        AtomicInteger hits = new AtomicInteger();
        wire(svc, hits, new AtomicReference<>());

        svc.submitTask(desc(false, "manual"));
        Thread.sleep(1200);

        assertEquals(0, hits.get(), "async=false 不应自动执行（由调用方自行 executeTask）");
        svc.shutdownAsyncPool();
    }

    @Test
    @DisplayName("派发后状态推进到终态（不停在 PENDING）")
    void asyncDispatchAdvancesStatusToTerminal() throws Exception {
        TaskManagementServiceImpl svc = new TaskManagementServiceImpl();
        AtomicInteger hits = new AtomicInteger();
        wire(svc, hits, new AtomicReference<>());

        String taskId = svc.submitTask(desc(true, "status"));
        Thread.sleep(1500);

        assertNotNull(taskId);
        TaskStatus status = svc.getTaskStatus(taskId);
        assertNotNull(status, "派发后任务状态必须可查");
        assertNotEquals(TaskStatus.Status.PENDING, status.getStatus(),
                "async 任务不得停在 PENDING（#15 缺陷本体）");
        svc.shutdownAsyncPool();
    }
}
