package com.chinacreator.gzcm.runtime.core.task.service.impl;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.chinacreator.gzcm.runtime.core.task.callback.ITaskStatusCallback;
import com.chinacreator.gzcm.runtime.core.task.executor.ITaskExecutor;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.model.TaskExecutionPlan;
import com.chinacreator.gzcm.runtime.core.task.model.TaskStatus;
import com.chinacreator.gzcm.runtime.core.task.parser.ITaskParser;
import com.chinacreator.gzcm.runtime.core.task.persistence.ITaskPersistenceService;
import com.chinacreator.gzcm.runtime.core.task.service.ITaskManagementService;

/**
 * 任务管理服务 — PMO-72 W4：所有 submitTask / executeTask / 状态变更 全部落 PG
 * (runtime.task.persistence 走 Spring JdbcTemplate, JdbcTaskPersistenceService 实现,
 * 而非历史 DatabaseTaskPersistenceServiceImpl 的内存反射路径)。
 *
 * <p>双态：PG 不可达时 warn 不抛（Kafka 同思路），内存 ConcurrentMap 仍保留作热路径；
 * 启动时 {@link #onStartup} 从 PG 拉一次 plan 缓存到内存（兼容性兜底）。</p>
 */
@Service
public class TaskManagementServiceImpl implements ITaskManagementService {

    private static final Logger logger = LoggerFactory.getLogger(TaskManagementServiceImpl.class);

    private final Map<String, TaskDescription> tasks = new ConcurrentHashMap<>();
    private final Map<String, TaskExecutionPlan> plans = new ConcurrentHashMap<>();
    private final Map<String, TaskStatus> statuses = new ConcurrentHashMap<>();
    private final Map<String, ITaskParser> parsers = new HashMap<>();
    private final Map<String, ITaskExecutor> executors = new HashMap<>();

    private ITaskStatusCallback statusCallback;
    private ITaskPersistenceService persistenceService;

    /**
     * #15：async 任务派发池。守护线程、有界队列（256）、拒绝即显式 FAILED
     * （见 {@link #dispatchAsync}）。禁无界队列——队列无限增长会把 OOM 伪装成「任务排队中」。
     */
    private final java.util.concurrent.ThreadPoolExecutor asyncDispatchPool =
            new java.util.concurrent.ThreadPoolExecutor(
                    1, 4, 60L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(256),
                    r -> {
                        Thread t = new Thread(r, "task-async-dispatch");
                        t.setDaemon(true);
                        return t;
                    },
                    new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());

    /** #15：池关闭（容器停机时不再接受新派发，已在跑的允许收尾）。 */
    @jakarta.annotation.PreDestroy
    public void shutdownAsyncPool() {
        asyncDispatchPool.shutdown();
        try {
            if (!asyncDispatchPool.awaitTermination(20, java.util.concurrent.TimeUnit.SECONDS)) {
                logger.warn("async 派发池 20s 未收尾，强制关闭（已提交任务可能中断）");
                asyncDispatchPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            asyncDispatchPool.shutdownNow();
        }
    }

    @Override
    public String submitTask(TaskDescription taskDescription) throws TaskManagementException {
        String id = taskDescription.getTaskId();
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            taskDescription.setTaskId(id);
        }
        
        // 设置创建时间
        if (taskDescription.getCreateTime() == null) {
            taskDescription.setCreateTime(new Date());
        }
        
        tasks.put(id, taskDescription);
        
        // 初始化任务状态
        TaskStatus status = new TaskStatus();
        status.setTaskId(id);
        status.setStatus(TaskStatus.Status.PENDING);
        status.setProgress(0);
        status.setStartTime(new Date());
        status.setUpdateTime(new Date());
        statuses.put(id, status);
        
        // 持久化任务描述和状态
        if (persistenceService != null) {
            try {
                persistenceService.saveTask(taskDescription);
                persistenceService.saveStatus(status);
            } catch (Exception e) {
                logger.warn("持久化任务失败: taskId={}", id, e);
                // 不抛出异常，允许任务继续执行
            }
        }
        
        logger.info("任务已提交: taskId={}, taskName={}", id, taskDescription.getTaskName());
        // #15 修复（2026-11-28）：async=true 的任务此前只落库 PENDING 后无人派发（全仓
        // 无 async 消费点），提交方必须再手工 POST /task/{id}/execute。此处统一收敛：
        // async=true ⇒ 提交即交给派发线程池异步执行（不阻塞调用方）；
        // async=false ⇒ 保持原语义，由调用方自行 executeTask（同步派发）。
        if (Boolean.TRUE.equals(taskDescription.getAsync())) {
            dispatchAsync(id);
        }
        return id;
    }

    /**
     * #15：async 任务派发（单线程守护池，队列满时拒绝并标 FAILED，不静默丢任务）。
     *
     * <p>派发前把状态置为 RUNNING 由 {@link #executeTask} 内部完成；本方法只负责
     * 把执行挪出调用线程，异常一律落 FAILED + ERROR 日志（禁吞）。</p>
     */
    private void dispatchAsync(String taskId) {
        // E34（2026-11-28）：凭证必须在**提交线程**捕获。async 执行腿跑在池线程上，
        // 那里没有请求上下文 ⇒ CallerCredentialSource.current() 恒 EMPTY ⇒ 下游跨 JVM
        // 调用（如 KB_PROFILE_GENERATE → datanet curated/observations）403。
        // CallerCredentialSource.runWith 的纪律原文就写了这一条：载体必须在请求线程取。
        //
        // 注意：`current()` 内部读 spring-web 的 RequestContextHolder，而 runtime-task 模块
        // 不（也不该）依赖 spring-web 才被 set 进 classpath；缺依赖时 `current()` 会抛
        // NoClassDefFoundError（实测：单测里 ClassNotFound）。故此处用反射 + Throwable 兜住，
        // 缺 spring-web 的宿主（如纯 runtime-task 单测）降级为 EMPTY 而非炸掉派发。
        final com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.Carrier caller =
                captureCallerCredentialSafely();
        try {
            asyncDispatchPool.submit(() ->
                    com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.runWith(caller, () -> {
                        try {
                            executeTask(taskId);
                        } catch (Exception e) {
                            logger.error("异步派发执行失败 taskId={}", taskId, e);
                            try {
                                setStatus(taskId, TaskStatus.Status.FAILED);
                            } catch (Exception ignored) {
                                // 状态收敛失败仅记录，不掩盖原始执行异常
                                logger.warn("异步派发失败后状态收敛也失败 taskId={}", taskId);
                            }
                        }
                    }));
            logger.info("异步任务已派发: taskId={} activeAsync={} credentialRelayed={}",
                    taskId, asyncDispatchPool.getActiveCount(), caller != null && caller.present());
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // 队列满/池关闭：显式失败，禁止任务永久停在 PENDING
            logger.error("异步派发被拒绝（队列已满或池已关闭）taskId={}", taskId, e);
            setStatus(taskId, TaskStatus.Status.FAILED);
        }
    }

    /**
     * 安全取调用方凭证载体（E34）。
     *
     * <p>{@code CallerCredentialSource.current()} 的读请求上下文腿依赖 spring-web
     * （{@code RequestContextHolder}）。runtime-task 本不需要 web 运行时（它既被 gateway
     * 聚合加载，也被单独 task 引擎宿主使用），但若 classpath 上没 spring-web，
     * 直接调用会抛 {@link NoClassDefFoundError}，把「派发一个任务」变成致命错误。
     * 故此处兜住 {@link Throwable}（含 Error，正是 NoClassDefFoundError 的父类），
     * 缺依赖即降级为 EMPTY —— 语义正确（确实没有请求上下文），派发不被阻断。</p>
     */
    private static com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.Carrier
            captureCallerCredentialSafely() {
        try {
            return com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.current();
        } catch (LinkageError | RuntimeException e) {
            // 缺 spring-web（NoClassDefFoundError）或类初始化失败 → 无凭证可得，非错误
            logger.debug("调用方凭证捕获不可用（宿主缺请求上下文能力），按无凭证派发: {}", e.toString());
            return com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.Carrier.EMPTY;
        }
    }

    @Override
    public TaskExecutionPlan parseTask(String taskId) throws TaskManagementException {
        TaskDescription desc = tasks.get(taskId);
        if (desc == null) {
            // 尝试从持久化服务加载
            if (persistenceService != null) {
                try {
                    desc = persistenceService.getTask(taskId);
                    if (desc != null) {
                        tasks.put(taskId, desc);
                    }
                } catch (Exception e) {
                    logger.warn("从持久化服务加载任务失败: taskId={}", taskId, e);
                }
            }
            if (desc == null) {
                throw new TaskManagementException("task not found: " + taskId);
            }
        }
        
        // 查找支持该任务类型的解析器
        ITaskParser parser = findParser(desc.getTaskType());
        if (parser == null) {
            throw new TaskManagementException("No parser found for task type: " + desc.getTaskType());
        }
        
        // 使用解析器解析任务
        TaskExecutionPlan plan;
        try {
            parser.validate(desc);
            plan = parser.parse(desc);
        } catch (ITaskParser.TaskParseException e) {
            throw new TaskManagementException("Task parse failed: " + e.getMessage(), e);
        }
        
        plans.put(taskId, plan);
        
        // 更新任务状态
        TaskStatus status = statuses.get(taskId);
        if (status == null) {
            status = new TaskStatus();
            status.setTaskId(taskId);
        }
        status.setStatus(TaskStatus.Status.PARSED);
        status.setUpdateTime(new Date());
        statuses.put(taskId, status);
        
        // 持久化执行计划和状态
        if (persistenceService != null) {
            try {
                persistenceService.savePlan(plan);
                persistenceService.saveStatus(status);
            } catch (Exception e) {
                logger.warn("持久化执行计划失败: taskId={}", taskId, e);
            }
        }
        
        logger.info("任务已解析: taskId={}", taskId);
        return plan;
    }

    @Override
    public String executeTask(String taskId) throws TaskManagementException {
        // 获取执行计划
        TaskExecutionPlan plan = plans.get(taskId);
        if (plan == null) {
            // 尝试从持久化服务加载
            if (persistenceService != null) {
                try {
                    plan = persistenceService.getPlan(taskId);
                    if (plan != null) {
                        plans.put(taskId, plan);
                    }
                } catch (Exception e) {
                    logger.warn("从持久化服务加载执行计划失败: taskId={}", taskId, e);
                }
            }
            if (plan == null) {
                // 如果计划不存在，先解析
                plan = parseTask(taskId);
            }
        }
        
        // 获取任务状态
        TaskStatus status = statuses.get(taskId);
        if (status == null) {
            status = new TaskStatus();
            status.setTaskId(taskId);
        }
        
        // 更新状态为运行中
        status.setStatus(TaskStatus.Status.RUNNING);
        status.setStartTime(new Date());
        status.setUpdateTime(new Date());
        statuses.put(taskId, status);
        
        if (statusCallback != null) {
            statusCallback.onStatusUpdate(status);
        }
        
        if (persistenceService != null) {
            try {
                persistenceService.saveStatus(status);
            } catch (Exception e) {
                logger.warn("持久化任务状态失败: taskId={}", taskId, e);
            }
        }
        
        // 查找执行器
        ITaskExecutor executor = findExecutor(plan);
        if (executor == null) {
            throw new TaskManagementException("No executor found for task: " + taskId);
        }
        
        // 执行任务
        String result;
        try {
            result = executor.execute(plan, statusCallback);
            
            // 更新状态为成功
            status.setStatus(TaskStatus.Status.SUCCEEDED);
            status.setEndTime(new Date());
            status.setProgress(100);
            status.setResult(result);
            status.setUpdateTime(new Date());
            
        } catch (ITaskExecutor.TaskExecutionException e) {
            // 更新状态为失败
            status.setStatus(TaskStatus.Status.FAILED);
            status.setEndTime(new Date());
            status.setErrorMessage(e.getMessage());
            status.setErrorStack(getStackTrace(e));
            status.setUpdateTime(new Date());
            
            if (statusCallback != null) {
                statusCallback.onError(taskId, e.getMessage(), getStackTrace(e));
            }
            
            throw new TaskManagementException("Task execution failed: " + e.getMessage(), e);
        }
        
        statuses.put(taskId, status);
        
        if (statusCallback != null) {
            statusCallback.onStatusUpdate(status);
        }
        
        if (persistenceService != null) {
            try {
                persistenceService.saveStatus(status);
                // PMO-72 W4: 任务完成时同步更新 td_runtime_task_plan.last_run_at + last_status
                persistPlanLastRunOnFinish(taskId, status);
            } catch (Exception e) {
                logger.warn("持久化任务状态失败: taskId={}", taskId, e);
            }
        }
        
        logger.info("任务执行完成: taskId={}, status={}", taskId, status.getStatus());
        return result;
    }

    /**
     * PMO-72 W4: executeTask 完成后落 plan.last_run_at + last_status.
     * 失败容忍：PG 不可达时 warn 不抛（Kafka 同思路，不阻塞主流程）。
     */
    private void persistPlanLastRunOnFinish(String taskId, TaskStatus status) {
        if (!(persistenceService instanceof com.chinacreator.gzcm.runtime.core.task.persistence.impl.JdbcTaskPersistenceService)) {
            return;
        }
        try {
            com.chinacreator.gzcm.runtime.core.task.persistence.impl.JdbcTaskPersistenceService jdbc =
                    (com.chinacreator.gzcm.runtime.core.task.persistence.impl.JdbcTaskPersistenceService) persistenceService;
            boolean ok = jdbc.markLastRun(taskId,
                    status.getEndTime() != null ? status.getEndTime() : new Date(),
                    status.getStatus() != null ? status.getStatus().name() : null);
            if (!ok) {
                logger.warn("persistPlanLastRunOnFinish: 落 PG plan.last_run_at 失败 taskId={}", taskId);
            }
        } catch (Exception e) {
            logger.warn("persistPlanLastRunOnFinish: 异常 taskId={}", taskId, e);
        }
    }
    
    /**
     * 查找支持指定任务类型的解析器
     */
    private ITaskParser findParser(String taskType) {
        if (taskType == null) {
            return null;
        }
        
        // 直接查找
        ITaskParser parser = parsers.get(taskType);
        if (parser != null && parser.supports(taskType)) {
            return parser;
        }
        
        // 遍历所有解析器查找支持的
        for (ITaskParser p : parsers.values()) {
            if (p.supports(taskType)) {
                return p;
            }
        }
        
        return null;
    }
    
    /**
     * 查找执行器
     */
    private ITaskExecutor findExecutor(TaskExecutionPlan plan) {
        if (plan == null || plan.getSteps() == null || plan.getSteps().isEmpty()) {
            return null;
        }
        
        // 从执行计划的第一个步骤中获取执行器类型
        TaskExecutionPlan.ExecutionStep step = plan.getSteps().get(0);
        String executorType = step.getExecutor();
        
        if (executorType != null) {
            ITaskExecutor executor = executors.get(executorType);
            if (executor != null) {
                return executor;
            }
        }
        
        // 如果没有找到，尝试使用步骤类型
        String stepType = step.getStepType();
        if (stepType != null) {
            ITaskExecutor executor = executors.get(stepType);
            if (executor != null) {
                return executor;
            }
        }
        
        return null;
    }
    
    /**
     * 获取异常堆栈信息
     */
    private String getStackTrace(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        
        java.io.StringWriter sw = new java.io.StringWriter();
        java.io.PrintWriter pw = new java.io.PrintWriter(sw);
        throwable.printStackTrace(pw);
        return sw.toString();
    }

    @Override
    public String submitAndExecute(TaskDescription taskDescription) throws TaskManagementException {
        String id = submitTask(taskDescription);
        parseTask(id);
        return executeTask(id);
    }

    @Override
    public TaskStatus getTaskStatus(String taskId) throws TaskManagementException {
        // 先从内存缓存读取
        TaskStatus status = statuses.get(taskId);
        if (status != null) {
            return status;
        }
        
        // 如果内存中没有，从持久化服务加载
        if (persistenceService != null) {
            try {
                status = persistenceService.getStatus(taskId);
                if (status != null) {
                    // 加载到内存缓存
                    statuses.put(taskId, status);
                    return status;
                }
            } catch (Exception e) {
                logger.warn("从持久化服务加载任务状态失败: taskId={}", taskId, e);
            }
        }
        
        return null;
    }

    @Override
    public void cancelTask(String taskId) throws TaskManagementException {
        setStatus(taskId, TaskStatus.Status.CANCELLED);
    }

    @Override
    public void pauseTask(String taskId) throws TaskManagementException {
        setStatus(taskId, TaskStatus.Status.PAUSED);
    }

    @Override
    public void resumeTask(String taskId) throws TaskManagementException {
        setStatus(taskId, TaskStatus.Status.RUNNING);
    }

    @Override
    public List<TaskDescription> queryTasks(Map<String, Object> condition, int offset, int limit)
            throws TaskManagementException {
        if (persistenceService != null) {
            try {
                Map<String, Object> taskCondition = removeStatusCondition(condition);
                List<TaskDescription> persisted = persistenceService.queryTasks(taskCondition, 0, Integer.MAX_VALUE);
                if (persisted != null) {
                    List<TaskDescription> filtered = applyTaskFilters(persisted, condition, true);
                    for (TaskDescription task : filtered) {
                        tasks.put(task.getTaskId(), task);
                    }
                    return paginate(filtered, offset, limit);
                }
            } catch (Exception e) {
                logger.warn("从持久化服务查询任务失败", e);
            }
        }

        List<TaskDescription> result = applyTaskFilters(new ArrayList<>(tasks.values()), condition, false);
        return paginate(result, offset, limit);
    }

    private Map<String, Object> removeStatusCondition(Map<String, Object> condition) {
        if (condition == null || condition.isEmpty()) {
            return condition;
        }
        Map<String, Object> result = new HashMap<>(condition);
        result.remove("status");
        return result;
    }

    private List<TaskDescription> applyTaskFilters(List<TaskDescription> source, Map<String, Object> condition,
            boolean usePersistenceStatusLookup) {
        List<TaskDescription> result = source;
        if (condition != null && !condition.isEmpty()) {
            result = result.stream()
                    .filter(task -> matchesTaskCondition(task, condition, usePersistenceStatusLookup))
                    .sorted((a, b) -> {
                        Date ca = a.getCreateTime();
                        Date cb = b.getCreateTime();
                        if (ca == null && cb == null) {
                            return 0;
                        }
                        if (ca == null) {
                            return 1;
                        }
                        if (cb == null) {
                            return -1;
                        }
                        return cb.compareTo(ca);
                    })
                    .collect(java.util.stream.Collectors.toList());
        }
        return result;
    }

    private boolean matchesTaskCondition(TaskDescription task, Map<String, Object> condition,
            boolean usePersistenceStatusLookup) {
        if (condition.containsKey("taskType")
                && (task.getTaskType() == null || !task.getTaskType().equals(condition.get("taskType")))) {
            return false;
        }
        if (condition.containsKey("status")) {
            TaskStatus status = resolveTaskStatus(task.getTaskId(), usePersistenceStatusLookup);
            if (status == null || status.getStatus() == null
                    || !status.getStatus().name().equals(String.valueOf(condition.get("status")))) {
                return false;
            }
        }
        if (condition.containsKey("tenantId")
                && (task.getTenantId() == null || !task.getTenantId().equals(condition.get("tenantId")))) {
            return false;
        }
        if (condition.containsKey("createdBy")
                && (task.getCreatedBy() == null || !task.getCreatedBy().equals(condition.get("createdBy")))) {
            return false;
        }
        return true;
    }

    private TaskStatus resolveTaskStatus(String taskId, boolean usePersistenceLookup) {
        TaskStatus status = statuses.get(taskId);
        if (status != null || !usePersistenceLookup || persistenceService == null) {
            return status;
        }
        try {
            status = persistenceService.getStatus(taskId);
            if (status != null) {
                statuses.put(taskId, status);
            }
            return status;
        } catch (Exception e) {
            logger.warn("浠庢寔涔呭寲鏈嶅姟鍔犺浇浠诲姟鐘舵€佸け璐? taskId={}", taskId, e);
            return null;
        }
    }

    private <T> List<T> paginate(List<T> source, int offset, int limit) {
        int safeOffset = Math.max(0, offset);
        int safeLimit = limit <= 0 ? Integer.MAX_VALUE : limit;
        int fromIndex = Math.min(safeOffset, source.size());
        int toIndex = Math.min(fromIndex + safeLimit, source.size());
        return new ArrayList<>(source.subList(fromIndex, toIndex));
    }

    @Override
    public Map<String, Object> getTaskStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        int running = 0, pending = 0, succeeded = 0, failed = 0, cancelled = 0;
        Integer total = null;

        // D119（2026-11-15）：列表已走 PG（D115 打开持久化），统计若仍数内存 map，
        // 两个端点就是两套口径 —— 实测列表 total=20 / 统计 total=9，交叉对账必红。
        // 这里统一到同一个库口径；仅当持久化不可用时才退回内存。
        if (persistenceService instanceof com.chinacreator.gzcm.runtime.core.task.persistence.impl.JdbcTaskPersistenceService jdbc) {
            try {
                Map<String, Integer> byStatus = jdbc.countStatusByCategory();
                running = byStatus.getOrDefault("RUNNING", 0);
                pending = byStatus.getOrDefault("PENDING", 0);
                succeeded = byStatus.getOrDefault("SUCCEEDED", 0);
                failed = byStatus.getOrDefault("FAILED", 0);
                cancelled = byStatus.getOrDefault("CANCELLED", 0);
                total = jdbc.countTasks(null);
            } catch (Exception e) {
                logger.warn("getTaskStats: PG 统计失败，退回内存口径", e);
                total = null;
            }
        }

        if (total == null) {
            for (TaskStatus s : statuses.values()) {
                if (s.getStatus() == null) continue;
                switch (s.getStatus()) {
                    case RUNNING: running++; break;
                    case PENDING: pending++; break;
                    case SUCCEEDED: succeeded++; break;
                    case FAILED: failed++; break;
                    case CANCELLED: cancelled++; break;
                    default: break;
                }
            }
            total = statuses.size();
        }

        stats.put("total", total);
        stats.put("running", running);
        stats.put("pending", pending);
        stats.put("succeeded", succeeded);
        stats.put("failed", failed);
        stats.put("cancelled", cancelled);
        return stats;
    }

    @Override
    public int countTasks(Map<String, Object> condition) throws TaskManagementException {
        // 与 queryTasks 同一数据源与过滤逻辑：取全量后按条件过滤再计数，
        // 保证「列表 total」与「列表实际能翻出来的行数」恒等（D119）。
        return queryTasks(condition, 0, Integer.MAX_VALUE).size();
    }

    @Override
    public TaskDescription getTaskDescription(String taskId) throws TaskManagementException {
        // 先从内存缓存读取
        TaskDescription task = tasks.get(taskId);
        if (task != null) {
            return task;
        }
        
        // 如果内存中没有，从持久化服务加载
        if (persistenceService != null) {
            try {
                task = persistenceService.getTask(taskId);
                if (task != null) {
                    // 加载到内存缓存
                    tasks.put(taskId, task);
                    return task;
                }
            } catch (Exception e) {
                logger.warn("从持久化服务加载任务描述失败: taskId={}", taskId, e);
            }
        }
        
        return null;
    }

    @Override
    public TaskExecutionPlan getTaskExecutionPlan(String taskId) throws TaskManagementException {
        // 先从内存缓存读取
        TaskExecutionPlan plan = plans.get(taskId);
        if (plan != null) {
            return plan;
        }
        
        // 如果内存中没有，从持久化服务加载
        if (persistenceService != null) {
            try {
                plan = persistenceService.getPlan(taskId);
                if (plan != null) {
                    // 加载到内存缓存
                    plans.put(taskId, plan);
                    return plan;
                }
            } catch (Exception e) {
                logger.warn("从持久化服务加载执行计划失败: taskId={}", taskId, e);
            }
        }
        
        return null;
    }

    @Override
    public void registerParser(String taskType, ITaskParser parser) {
        parsers.put(taskType, parser);
    }

    @Override
    public void registerExecutor(String executorType, ITaskExecutor executor) {
        executors.put(executorType, executor);
    }

    @Autowired
    public void setStatusCallback(ITaskStatusCallback callback) {
        this.statusCallback = callback;
    }
    
    @Autowired
    public void setPersistenceService(ITaskPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    /**
     * PMO-72 W4 — 启动时从 PG 恢复所有计划到内存（@PostConstruct）。
     *
     * <p>兼容重启：进程冷启动时, 业务进程重启前 submitTask 的任务已 sysman 落 PG,
     * 这里把 td_runtime_task_plan.is_deleted=0 一次性拉回来填到 plans map, 使
     * {@link #getTaskExecutionPlan(String)} / {@link #executeTask(String)} 立即命中
     * 内存。</p>
     *
     * <p>失败容忍：PG 不可达时静默降级（warn 不抛），避免 PG 抖动阻止 gateway 启动。</p>
     */
    @jakarta.annotation.PostConstruct
    public void onStartup() {
        if (persistenceService == null) {
            logger.warn("onStartup: persistenceService 未注入, 跳过 PG 计划恢复");
            return;
        }
        try {
            List<TaskDescription> persistedTasks = persistenceService.queryTasks(
                    new HashMap<>(), 0, 1000);
            if (persistedTasks != null) {
                for (TaskDescription td : persistedTasks) {
                    if (td == null || td.getTaskId() == null) {
                        continue;
                    }
                    tasks.put(td.getTaskId(), td);
                }
            }
            for (String taskId : tasks.keySet()) {
                TaskExecutionPlan p;
                try {
                    p = persistenceService.getPlan(taskId);
                } catch (Exception e) {
                    logger.warn("onStartup: getPlan 失败 taskId={}", taskId, e);
                    continue;
                }
                if (p != null) {
                    plans.put(taskId, p);
                }
            }
            logger.info("onStartup: PG 恢复 {} 个任务 + {} 个执行计划",
                    tasks.size(), plans.size());
        } catch (Exception e) {
            logger.warn("onStartup: PG 计划恢复失败（双态降级, 不阻断启动）", e);
        }
    }

    private void setStatus(String taskId, TaskStatus.Status s) {
        TaskStatus status = statuses.get(taskId);
        if (status == null) {
            // 尝试从持久化服务加载
            if (persistenceService != null) {
                try {
                    status = persistenceService.getStatus(taskId);
                } catch (Exception e) {
                    logger.warn("从持久化服务加载任务状态失败: taskId={}", taskId, e);
                }
            }
            
            if (status == null) {
                status = new TaskStatus();
                status.setTaskId(taskId);
            }
        }
        
        status.setStatus(s);
        status.setUpdateTime(new Date());
        statuses.put(taskId, status);
        
        // 持久化状态
        if (persistenceService != null) {
            try {
                persistenceService.saveStatus(status);
            } catch (Exception e) {
                logger.warn("持久化任务状态失败: taskId={}", taskId, e);
            }
        }
    }
    
    /**
     * 记录任务执行记录
     */
    private void recordTaskExecution(String taskId, TaskStatus status, String result) {
        try {
            // 使用 SystemDatabaseAccess 记录执行记录
            com.chinacreator.gzcm.runtime.core.database.ISystemDatabaseAccess databaseAccess = 
                new com.chinacreator.gzcm.runtime.core.database.impl.SystemDatabaseAccessImpl();
            
            String executionId = UUID.randomUUID().toString();
            String sql = "INSERT INTO TD_RUNTIME_TASK_EXECUTION (" +
                "EXECUTION_ID, TASK_ID, STATUS, START_TIME, END_TIME, DURATION, " +
                "RESULT, ERROR_MESSAGE, ERROR_STACK, EXECUTION_NODE_ID, CREATED_TIME" +
                ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())";
            
            long duration = 0;
            if (status.getStartTime() != null && status.getEndTime() != null) {
                duration = status.getEndTime().getTime() - status.getStartTime().getTime();
            }
            
            String executionNodeId = null;
            if (status.getMetrics() != null && status.getMetrics().containsKey("executionNodeId")) {
                executionNodeId = (String) status.getMetrics().get("executionNodeId");
            }
            
            databaseAccess.executeUpdate(sql,
                executionId,
                taskId,
                status.getStatus() != null ? status.getStatus().name() : null,
                status.getStartTime(),
                status.getEndTime(),
                duration,
                result,
                status.getErrorMessage(),
                status.getErrorStack(),
                executionNodeId
            );
            
            logger.debug("任务执行记录已保存: executionId={}, taskId={}", executionId, taskId);
        } catch (Exception e) {
            logger.warn("记录任务执行记录失败: taskId={}", taskId, e);
        }
    }
}

