package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolDiagnostics;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolRecoveryControl;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionRequest;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionResult;
import com.YJ1ng.threadpool.sdk.domain.DeadlockSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolHealingSnapshot;
import com.YJ1ng.threadpool.sdk.domain.RunningTaskSnapshot;
import com.YJ1ng.threadpool.sdk.domain.ThreadStackSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;

import com.YJ1ng.threadpool.sdk.domain.CompletionSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;
import com.YJ1ng.threadpool.sdk.service.impl.container.ManagedThreadShutdownProbe;
import com.YJ1ng.threadpool.sdk.service.impl.monitor.MonitorHeartbeat;
import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** {@link DynamicThreadPoolManager} 的实现：持有状态，其余能力委托给协作组件。 */
public class DynamicThreadPoolManagerImpl implements DynamicThreadPoolManager,
        DynamicThreadPoolDiagnostics, DynamicThreadPoolRecoveryControl {

    final List<PoolDefinition> poolDefinitions;
    final long shutdownAwaitMillis;
    final int timeoutSchedulerThreads;
    final int requestedCompletionCapacity;
    final ResizableQueueImplementation resizableQueueImplementation;
    final ThreadFactory threadFactory;
    final ScheduledExecutorService managedRecoveryScheduler;
    final boolean managedRecoverySchedulerOwnedByContainer;
    final long monitorStallMillis;
    final TaskRelationshipPolicy relationshipPolicy;
    final ManagedThreadShutdownProbe managedThreadShutdownProbe;
    final boolean managedThreadShutdownProbeAvailable;

    final ManagerCore core = new ManagerCore();
    final ResultPublisher publisher = new ResultPublisher(this, core);
    final TaskEngine taskEngine = new TaskEngine(this, core, publisher);
    private final TaskSubmitter submitter;
    final PoolQuerySupport querySupport;
    private final HealingQuerySupport healingQuerySupport;
    private final HealingRecoverySupport healingRecoverySupport;
    private final ManagerLifecycle lifecycle;

    final AtomicReference<ManagerState> state = new AtomicReference<ManagerState>(ManagerState.NEW);
    final Object lifecycleMonitor = new Object();
    final AtomicInteger activeSubmissions = new AtomicInteger();
    volatile Map<String, PoolRuntime> pools = Collections.emptyMap();
    volatile ScheduledThreadPoolExecutor timeoutScheduler;
    volatile ScheduledExecutorService recoveryScheduler;
    volatile boolean recoverySchedulerOwned;
    volatile ScheduledFuture<?> recoveryMonitorFuture;
    volatile ScheduledFuture<?> timeoutSentinelFuture;
    volatile MonitorHeartbeat recoveryMonitorHeartbeat = new MonitorHeartbeat();
    volatile MonitorHeartbeat timeoutSentinelHeartbeat = new MonitorHeartbeat();
    volatile boolean recoveryMonitorUnhealthy;
    volatile Object generationIdentity = new Object();
    final AtomicBoolean managedThreadShutdownSignal = new AtomicBoolean(false);
    volatile CountDownLatch shutdownCompleted = new CountDownLatch(1);
    volatile List<ThreadPoolExecutor> lingeringExecutors = Collections.emptyList();
    Thread shutdownOwner;

    public DynamicThreadPoolManagerImpl(List<PoolDefinition> poolDefinitions,
                                        long shutdownAwaitMillis,
                                        int timeoutSchedulerThreads,
                                        ThreadFactory threadFactory) {
        this(poolDefinitions, shutdownAwaitMillis, timeoutSchedulerThreads,
                0, threadFactory, null, false, ResizableQueueImplementation.LOCKED,
                30000L, TaskRelationshipPolicy.disabled());
    }

    public DynamicThreadPoolManagerImpl(List<PoolDefinition> poolDefinitions,
                                        long shutdownAwaitMillis,
                                        int timeoutSchedulerThreads,
                                        ThreadFactory threadFactory,
                                        ScheduledExecutorService recoveryScheduler,
                                        boolean recoverySchedulerManaged) {
        this(poolDefinitions, shutdownAwaitMillis, timeoutSchedulerThreads,
                0, threadFactory, recoveryScheduler, recoverySchedulerManaged,
                ResizableQueueImplementation.LOCKED, 30000L,
                TaskRelationshipPolicy.disabled());
    }

    public DynamicThreadPoolManagerImpl(List<PoolDefinition> poolDefinitions,
                                        long shutdownAwaitMillis,
                                        int timeoutSchedulerThreads,
                                        int requestedCompletionCapacity,
                                        ThreadFactory threadFactory,
                                        ScheduledExecutorService recoveryScheduler,
                                        boolean recoverySchedulerManaged) {
        this(poolDefinitions, shutdownAwaitMillis, timeoutSchedulerThreads,
                requestedCompletionCapacity, threadFactory, recoveryScheduler,
                recoverySchedulerManaged, ResizableQueueImplementation.LOCKED,
                30000L, TaskRelationshipPolicy.disabled());
    }

    public DynamicThreadPoolManagerImpl(List<PoolDefinition> poolDefinitions,
                                        long shutdownAwaitMillis,
                                        int timeoutSchedulerThreads,
                                        int requestedCompletionCapacity,
                                        ThreadFactory threadFactory,
                                        ScheduledExecutorService recoveryScheduler,
                                        boolean recoverySchedulerManaged,
                                        ResizableQueueImplementation resizableQueueImplementation) {
        this(poolDefinitions, shutdownAwaitMillis, timeoutSchedulerThreads,
                requestedCompletionCapacity, threadFactory, recoveryScheduler,
                recoverySchedulerManaged, resizableQueueImplementation, 30000L,
                TaskRelationshipPolicy.disabled());
    }

    public DynamicThreadPoolManagerImpl(List<PoolDefinition> poolDefinitions,
                                        long shutdownAwaitMillis,
                                        int timeoutSchedulerThreads,
                                        int requestedCompletionCapacity,
                                        ThreadFactory threadFactory,
                                        ScheduledExecutorService recoveryScheduler,
                                        boolean recoverySchedulerManaged,
                                        ResizableQueueImplementation resizableQueueImplementation,
                                        long monitorStallMillis,
                                        TaskRelationshipPolicy relationshipPolicy) {
        this.poolDefinitions = poolDefinitions == null
                ? Collections.<PoolDefinition>emptyList()
                : new ArrayList<PoolDefinition>(poolDefinitions);
        this.shutdownAwaitMillis = shutdownAwaitMillis;
        this.timeoutSchedulerThreads = timeoutSchedulerThreads;
        this.requestedCompletionCapacity = requestedCompletionCapacity;
        this.resizableQueueImplementation = resizableQueueImplementation == null
                ? ResizableQueueImplementation.LOCKED : resizableQueueImplementation;
        this.threadFactory = threadFactory;
        this.managedRecoveryScheduler = recoveryScheduler;
        this.managedRecoverySchedulerOwnedByContainer = recoverySchedulerManaged;
        if (monitorStallMillis <= 0L) {
            throw new IllegalArgumentException("monitorStallMillis must be greater than zero");
        }
        this.monitorStallMillis = monitorStallMillis;
        this.relationshipPolicy = relationshipPolicy == null
                ? TaskRelationshipPolicy.disabled() : relationshipPolicy;
        this.managedThreadShutdownProbe = ManagedThreadShutdownProbe.defaultProbe();
        this.managedThreadShutdownProbeAvailable = managedThreadShutdownProbe.isAvailable();
        this.submitter = new TaskSubmitter(this);
        this.querySupport = new PoolQuerySupport(this);
        this.healingQuerySupport = new HealingQuerySupport(this);
        this.healingRecoverySupport = new HealingRecoverySupport(this, healingQuerySupport);
        this.lifecycle = new ManagerLifecycle(this);
    }

    // ------------------------------------------------------------------
    // 线程上下文清理器
    // ------------------------------------------------------------------

    @Override
    public void configureThreadContextCleaners(List<ThreadContextCleaner> cleaners) {
        if (cleaners == null) {
            return;
        }
        for (ThreadContextCleaner cleaner : cleaners) {
            if (cleaner != null) {
                core.cleaners.addIfAbsent(cleaner);
            }
        }
    }

    @Override
    public boolean registerThreadContextCleaner(ThreadContextCleaner cleaner) {
        if (cleaner == null) {
            throw new IllegalArgumentException("thread context cleaner must not be null");
        }
        return core.cleaners.addIfAbsent(cleaner);
    }

    @Override
    public boolean unregisterThreadContextCleaner(ThreadContextCleaner cleaner) {
        return cleaner != null && core.cleaners.remove(cleaner);
    }

    // ------------------------------------------------------------------
    // 提交 / 取消 / 查询 / 调整（委托）
    // ------------------------------------------------------------------

    @Override
    public Submission<Void> submit(String poolName, String taskKey, Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("task must not be null");
        }
        if (!beginSubmission()) {
            return Submission.rejected(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.SHUTDOWN,
                    poolName, taskKey, "thread pool manager is not accepting tasks");
        }
        try {
            return submitter.submit(poolName, taskKey, task);
        } finally {
            endSubmission();
        }
    }

    @Override
    public <T> Submission<T> submit(String poolName, TaskOptions options, Callable<T> task) {
        if (task == null) {
            throw new IllegalArgumentException("task must not be null");
        }
        if (!beginSubmission()) {
            return Submission.rejected(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.SHUTDOWN,
                    poolName, options == null ? null : options.getTaskKey(),
                    "thread pool manager is not accepting tasks");
        }
        try {
            return submitter.submit(poolName, options, task);
        } finally {
            endSubmission();
        }
    }

    @Override
    public boolean cancel(String poolName, String taskKey, boolean mayInterruptIfRunning) {
        return querySupport.cancel(poolName, taskKey, mayInterruptIfRunning);
    }

    @Override
    public boolean isRunning(String poolName, String taskKey) {
        return querySupport.isRunning(poolName, taskKey);
    }

    @Override
    public List<String> getPoolNames() {
        return querySupport.getPoolNames();
    }

    @Override
    public PoolSnapshot getSnapshot(String poolName) {
        return querySupport.getSnapshot(poolName);
    }

    @Override
    public List<PoolSnapshot> getAllSnapshots() {
        return querySupport.getAllSnapshots();
    }

    @Override
    public CompletionSnapshot getCompletionSnapshot() {
        return querySupport.getCompletionSnapshot();
    }

    @Override
    public void updatePoolConfig(String poolName, int coreSize, int maxSize,
                                 int queueCapacity, Long timeoutMillis) {
        querySupport.updatePoolConfig(poolName, coreSize, maxSize, queueCapacity, timeoutMillis);
    }

    @Override
    public List<PoolHealingSnapshot> getHealingPoolSnapshots() {
        return healingQuerySupport.getPoolSnapshots();
    }

    @Override
    public PoolHealingSnapshot getHealingPoolSnapshot(String poolName) {
        return healingQuerySupport.getPoolSnapshot(poolName);
    }

    @Override
    public List<RunningTaskSnapshot> getRunningTaskSnapshots(String poolName, int limit) {
        return healingQuerySupport.getRunningTasks(poolName, limit);
    }

    @Override
    public List<ThreadStackSnapshot> getThreadStackSnapshots(String poolName, int maxDepth) {
        return healingQuerySupport.getThreadStacks(poolName, maxDepth);
    }

    @Override
    public DeadlockSnapshot detectDeadlock() {
        return healingQuerySupport.detectDeadlock();
    }

    @Override
    public RecoveryActionResult executeRecoveryAction(RecoveryActionRequest request) {
        return healingRecoverySupport.executeRecoveryAction(request);
    }

    // ------------------------------------------------------------------
    // 生命周期（委托）
    // ------------------------------------------------------------------

    @Override
    public void start() {
        lifecycle.initialize();
    }

    @Override
    public void stop() {
        lifecycle.shutdown();
    }

    @Override
    public void stop(Runnable callback) {
        lifecycle.stopAsync(callback);
    }

    @Override
    public boolean isRunning() {
        return lifecycle.isRunning();
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    /** 对运维显式暴露真实生命周期状态，不与 Spring isRunning 语义混用。 */
    public String getLifecycleState() {
        return state.get().name();
    }

    String recoveryMonitorState() {
        ScheduledFuture<?> future = recoveryMonitorFuture;
        if (future == null) {
            recoveryMonitorUnhealthy = state.get() == ManagerState.RUNNING;
            return "UNAVAILABLE";
        }
        if (future.isCancelled()) {
            recoveryMonitorUnhealthy = state.get() == ManagerState.RUNNING;
            return "CANCELLED";
        }
        if (future.isDone()) {
            recoveryMonitorUnhealthy = true;
            return "FAILED";
        }
        if (recoveryScheduler instanceof ThreadPoolExecutor
                && ((ThreadPoolExecutor) recoveryScheduler).getQueue().size() > 0
                && ((ThreadPoolExecutor) recoveryScheduler).getPoolSize() == 0) {
            recoveryMonitorUnhealthy = true;
            return "STRANDED";
        }
        long now = System.nanoTime();
        if (recoveryMonitorHeartbeat.isStalled(now, monitorStallMillis)
                || timeoutSentinelHeartbeat.isStalled(now, monitorStallMillis)) {
            recoveryMonitorUnhealthy = true;
            return "STALLED";
        }
        recoveryMonitorUnhealthy = false;
        return "RUNNING";
    }

    boolean isRecoveryMonitorUnhealthy() {
        return recoveryMonitorUnhealthy;
    }

    void refreshRecoveryMonitorHealth() {
        recoveryMonitorState();
    }

    boolean observeManagedShutdown(String phase) {
        if (managedThreadShutdownSignal.get()) {
            return true;
        }
        if (!managedThreadShutdownProbeAvailable) {
            return false;
        }
        if (!managedThreadShutdownProbe.isCurrentThreadShutdown()) {
            return false;
        }
        if (managedThreadShutdownSignal.compareAndSet(false, true)) {
            lifecycle.requestManagedShutdown(phase);
        }
        return true;
    }

    private boolean beginSubmission() {
        if (state.get() != ManagerState.RUNNING) {
            return false;
        }
        activeSubmissions.incrementAndGet();
        // 与停机切换做二次确认：若状态已改变，本次提交不得穿过停机屏障。
        if (state.get() == ManagerState.RUNNING) {
            return true;
        }
        finishSubmission();
        return false;
    }

    private void endSubmission() {
        finishSubmission();
    }

    private void finishSubmission() {
        int remaining = activeSubmissions.decrementAndGet();
        if (remaining < 0) {
            activeSubmissions.incrementAndGet();
            throw new IllegalStateException("active submission counter underflow");
        }
        // 运行期不进入生命周期锁；仅停机真正等待最后一个提交者时唤醒。
        if (remaining == 0 && state.get() != ManagerState.RUNNING) {
            synchronized (lifecycleMonitor) {
                lifecycleMonitor.notifyAll();
            }
        }
    }
}
