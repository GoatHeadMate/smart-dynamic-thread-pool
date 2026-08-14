package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.ManagerConstants;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.common.NamedThreadFactory;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import com.YJ1ng.threadpool.sdk.service.impl.monitor.MonitorHeartbeat;
import com.YJ1ng.threadpool.sdk.service.impl.scheduler.ErrorCapturingScheduledCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 管理器生命周期：初始化、心跳巡检与可重试的多阶段停机。 */
final class ManagerLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManagerLifecycle.class);
    private static final long FOLLOWER_GRACE_MILLIS = 5000L;

    private final DynamicThreadPoolManagerImpl manager;
    /** 只有真正收敛后才移除并调用。 */
    private final List<Runnable> stopCallbacks = new ArrayList<Runnable>();
    private boolean lifecycleShutdownDispatching;

    ManagerLifecycle(DynamicThreadPoolManagerImpl manager) {
        this.manager = manager;
    }

    void initialize() {
        synchronized (manager.lifecycleMonitor) {
            ManagerState current = manager.state.get();
            if (current == ManagerState.RUNNING || current == ManagerState.SHUTTING_DOWN) {
                return;
            }
            if (current == ManagerState.STOP_FAILED) {
                throw new IllegalStateException(
                        "previous smart thread pool generation did not terminate; retry stop first");
            }
            if (current == ManagerState.TERMINATED) {
                for (ThreadPoolExecutor lingering : manager.lingeringExecutors) {
                    if (!lingering.isTerminated()) {
                        throw new IllegalStateException(
                                "previous smart thread pool generation is still alive: "
                                        + lingering.getClass().getSimpleName());
                    }
                }
                resetTerminatedGeneration();
            }

            PoolFactory.validate(manager.poolDefinitions, manager.timeoutSchedulerThreads,
                    manager.shutdownAwaitMillis, manager.requestedCompletionCapacity);
            int completionCapacity = PoolFactory.computeCompletionCapacity(
                    manager.poolDefinitions, manager.requestedCompletionCapacity);
            Map<String, Integer> quotas = PoolFactory.computeQuotas(
                    manager.poolDefinitions, completionCapacity);

            // 必须在预启动新代线程前切换代次身份并清理旧停机信号。
            manager.generationIdentity = new Object();
            manager.managedThreadShutdownSignal.set(false);
            manager.recoveryMonitorHeartbeat = new MonitorHeartbeat();
            manager.timeoutSentinelHeartbeat = new MonitorHeartbeat();
            manager.recoveryMonitorUnhealthy = false;

            ScheduledThreadPoolExecutor timeout = null;
            ThreadPoolExecutor completion = null;
            Map<String, PoolRuntime> built = new java.util.LinkedHashMap<String, PoolRuntime>();
            ScheduledExecutorService recovery = manager.managedRecoveryScheduler;
            boolean recoveryOwned = recovery != null
                    && !manager.managedRecoverySchedulerOwnedByContainer;
            try {
                timeout = PoolFactory.createTimeoutScheduler(
                        manager.timeoutSchedulerThreads, manager.threadFactory);
                completion = PoolFactory.createCompletionExecutor(
                        completionCapacity, manager.threadFactory);
                built.putAll(PoolFactory.createPools(
                        manager.poolDefinitions, quotas, manager.threadFactory,
                        manager.resizableQueueImplementation, manager));
                if (recovery == null) {
                    recovery = PoolFactory.createRecoveryScheduler(manager.threadFactory);
                    recoveryOwned = true;
                }
            } catch (RuntimeException failure) {
                shutdownCreatedExecutors(timeout, completion, built, recovery, recoveryOwned);
                throw failure;
            } catch (Error failure) {
                shutdownCreatedExecutors(timeout, completion, built, recovery, recoveryOwned);
                throw failure;
            }

            ExecutorRecovery timeoutRecovery = new ExecutorRecovery("timeout scheduler");
            timeoutRecovery.attach(timeout);
            ExecutorRecovery completionRecovery = new ExecutorRecovery("completion executor");
            completionRecovery.attach(completion);

            manager.timeoutScheduler = timeout;
            manager.core.completionExecutor = completion;
            manager.core.timeoutRecovery = timeoutRecovery;
            manager.core.completionRecovery = completionRecovery;
            manager.pools = Collections.unmodifiableMap(built);
            manager.recoveryScheduler = recovery;
            manager.recoverySchedulerOwned = recoveryOwned;
            try {
                manager.timeoutSentinelFuture = timeout.scheduleWithFixedDelay(
                        new ErrorCapturingScheduledCommand(this::runTimeoutSentinel),
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        TimeUnit.MILLISECONDS);
                manager.recoveryMonitorFuture = recovery.scheduleWithFixedDelay(
                        new ErrorCapturingScheduledCommand(this::runRecoveryPass),
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        TimeUnit.MILLISECONDS);
            } catch (RuntimeException failure) {
                shutdownCreatedExecutors(timeout, completion, built, recovery, recoveryOwned);
                throw failure;
            }

            manager.state.set(ManagerState.RUNNING);
            LOGGER.info("smart thread pool manager started: pools={}, completionCapacity={}, "
                            + "timeoutSchedulerThreads={}, taskRelationshipContext={}",
                    built.keySet(), completionCapacity, manager.timeoutSchedulerThreads,
                    manager.relationshipPolicy.requiresTaskContext());
        }
    }

    void stopAsync(Runnable callback) {
        if (callback == null) {
            throw new IllegalArgumentException("stop callback must not be null");
        }
        boolean invokeImmediately = false;
        boolean dispatch = false;
        synchronized (manager.lifecycleMonitor) {
            if (manager.state.get() == ManagerState.TERMINATED) {
                invokeImmediately = true;
            } else {
                stopCallbacks.add(callback);
                if (!lifecycleShutdownDispatching
                        && !(manager.state.get() == ManagerState.SHUTTING_DOWN
                        && manager.shutdownOwner != null)) {
                    lifecycleShutdownDispatching = true;
                    prepareAsyncShutdownAttempt();
                    dispatch = true;
                }
            }
        }
        if (invokeImmediately) {
            invokeCallback(callback);
        } else if (dispatch) {
            dispatchLifecycleShutdown(true);
        }
    }

    /** 当前受管线程只封闭入口并派发关闭，不等待自己所属执行器。 */
    void requestManagedShutdown(String phase) {
        boolean dispatch = false;
        synchronized (manager.lifecycleMonitor) {
            if (manager.state.get() == ManagerState.TERMINATED
                    || manager.state.get() == ManagerState.SHUTTING_DOWN) {
                return;
            }
            if (!lifecycleShutdownDispatching) {
                lifecycleShutdownDispatching = true;
                prepareAsyncShutdownAttempt();
                dispatch = true;
            }
        }
        if (dispatch) {
            LOGGER.warn("container managed-thread shutdown observed; stopping smart pools: phase={}",
                    phase);
            // 受管线程不能同步关闭自身；派发失败时保留 STOP_FAILED 等待 Spring 重试。
            dispatchLifecycleShutdown(false);
        }
    }

    void shutdown() {
        CountDownLatch barrier = null;
        boolean leader = false;
        synchronized (manager.lifecycleMonitor) {
            ManagerState state = manager.state.get();
            if (state == ManagerState.TERMINATED) {
                return;
            }
            if (state == ManagerState.SHUTTING_DOWN) {
                if (Thread.currentThread() == manager.shutdownOwner) {
                    return;
                }
                if (manager.shutdownOwner == null) {
                    manager.shutdownOwner = Thread.currentThread();
                    leader = true;
                } else {
                    barrier = manager.shutdownCompleted;
                }
            } else {
                if (state == ManagerState.STOP_FAILED
                        || manager.shutdownCompleted.getCount() == 0L) {
                    manager.shutdownCompleted = new CountDownLatch(1);
                }
                manager.state.set(ManagerState.SHUTTING_DOWN);
                manager.shutdownOwner = Thread.currentThread();
                leader = true;
            }
        }
        if (!leader) {
            awaitShutdownCompleted(barrier);
            return;
        }

        Throwable shutdownFailure = null;
        boolean quiescent = false;
        try {
            quiescent = performShutdownAttempt();
        } catch (Throwable failure) {
            shutdownFailure = failure;
            LOGGER.error("smart thread pool shutdown attempt failed", failure);
            try {
                forceKnownExecutors();
                quiescent = isFullyQuiescent();
            } catch (Throwable cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
        } finally {
            if (quiescent) {
                publishTerminationAndCallbacks();
            } else {
                publishStopFailed();
            }
        }
        if (shutdownFailure instanceof ThreadDeath) {
            throw (ThreadDeath) shutdownFailure;
        }
        if (shutdownFailure instanceof VirtualMachineError) {
            throw (VirtualMachineError) shutdownFailure;
        }
    }

    boolean isRunning() {
        ManagerState state = manager.state.get();
        return state == ManagerState.RUNNING
                || state == ManagerState.SHUTTING_DOWN
                || state == ManagerState.STOP_FAILED;
    }

    private boolean performShutdownAttempt() {
        LOGGER.info("smart thread pool manager shutting down, runningTasks={}",
                manager.core.runningTasks.size());
        cancelMonitor(manager.recoveryMonitorFuture);
        cancelMonitor(manager.timeoutSentinelFuture);

        long gracefulDeadline = ManagerUtils.deadlineAfterMillis(manager.shutdownAwaitMillis);
        awaitActiveSubmissions(gracefulDeadline);
        List<ThreadPoolExecutor> businessExecutors = businessExecutors();
        for (ThreadPoolExecutor executor : businessExecutors) {
            executor.shutdown();
        }
        awaitExecutors(businessExecutors, gracefulDeadline);
        for (ThreadPoolExecutor executor : businessExecutors) {
            if (!executor.isTerminated()) {
                executor.shutdownNow();
            }
        }
        awaitExecutors(businessExecutors, shortDeadline());

        manager.publisher.cancelTrackedTasks();
        forceKnownExecutors();
        manager.core.timeoutRecovery = null;
        manager.core.completionRecovery = null;
        boolean quiescent = isFullyQuiescent();
        if (quiescent) {
            LOGGER.info("smart thread pool manager stopped");
        } else {
            LOGGER.error("smart thread pool shutdown incomplete: lingeringExecutors={}, "
                            + "runningTasks={}, activeSubmissions={}, recoveryMonitorState={}",
                    manager.lingeringExecutors.size(), manager.core.runningTasks.size(),
                    manager.activeSubmissions.get(), manager.recoveryMonitorState());
        }
        return quiescent;
    }

    private void forceKnownExecutors() {
        if (manager.timeoutScheduler != null) {
            manager.timeoutScheduler.shutdownNow();
        }
        if (manager.recoveryScheduler instanceof ThreadPoolExecutor
                && manager.recoverySchedulerOwned) {
            ((ThreadPoolExecutor) manager.recoveryScheduler).shutdownNow();
        }
        List<ThreadPoolExecutor> forced = businessExecutors();
        if (manager.timeoutScheduler != null) {
            forced.add(manager.timeoutScheduler);
        }
        if (manager.recoveryScheduler instanceof ThreadPoolExecutor
                && manager.recoverySchedulerOwned) {
            forced.add((ThreadPoolExecutor) manager.recoveryScheduler);
        }
        awaitExecutors(forced, shortDeadline());

        ThreadPoolExecutor completion = manager.core.completionExecutor;
        if (completion != null) {
            completion.shutdown();
            awaitExecutors(Collections.singletonList(completion), shortDeadline());
            if (!completion.isTerminated()) {
                manager.publisher.abandonDroppedCompletions(completion.shutdownNow());
                awaitExecutors(Collections.singletonList(completion), shortDeadline());
            }
        }
    }

    private boolean isFullyQuiescent() {
        List<ThreadPoolExecutor> all = businessExecutors();
        if (manager.timeoutScheduler != null) {
            all.add(manager.timeoutScheduler);
        }
        if (manager.recoveryScheduler instanceof ThreadPoolExecutor
                && manager.recoverySchedulerOwned) {
            all.add((ThreadPoolExecutor) manager.recoveryScheduler);
        }
        if (manager.core.completionExecutor != null) {
            all.add(manager.core.completionExecutor);
        }
        List<ThreadPoolExecutor> alive = new ArrayList<ThreadPoolExecutor>();
        for (ThreadPoolExecutor executor : all) {
            if (!executor.isTerminated() && !alive.contains(executor)) {
                alive.add(executor);
            }
        }
        manager.lingeringExecutors = Collections.unmodifiableList(alive);
        if (!alive.isEmpty() || manager.activeSubmissions.get() != 0
                || !manager.core.runningTasks.isEmpty()) {
            return false;
        }
        for (PoolRuntime runtime : manager.pools.values()) {
            if (runtime.completionPermits.availablePermits() != runtime.completionCapacity) {
                return false;
            }
        }
        return monitorTerminal(manager.recoveryMonitorFuture)
                && monitorTerminal(manager.timeoutSentinelFuture);
    }

    private void runTimeoutSentinel() {
        try {
            manager.observeManagedShutdown("timeout-scheduler-sentinel");
        } finally {
            manager.timeoutSentinelHeartbeat.markCompleted();
            manager.refreshRecoveryMonitorHealth();
        }
    }

    private void runRecoveryPass() {
        try {
            if (manager.state.get() != ManagerState.RUNNING) {
                return;
            }
            if (manager.observeManagedShutdown("recovery-monitor")) {
                return;
            }
            for (PoolRuntime runtime : manager.pools.values()) {
                attemptRecovery(runtime.recovery);
            }
            attemptRecovery(manager.core.timeoutRecovery);
            attemptRecovery(manager.core.completionRecovery);
        } finally {
            manager.recoveryMonitorHeartbeat.markCompleted();
            manager.refreshRecoveryMonitorHealth();
        }
    }

    private void attemptRecovery(ExecutorRecovery recovery) {
        if (recovery == null) {
            return;
        }
        try {
            recovery.attemptRecovery();
        } catch (Throwable failure) {
            if (failure instanceof ThreadDeath) {
                throw (ThreadDeath) failure;
            }
            if (failure instanceof VirtualMachineError) {
                throw (VirtualMachineError) failure;
            }
            LOGGER.warn("smart executor recovery pass isolated failure: {}", failure.toString());
        }
    }

    private void prepareAsyncShutdownAttempt() {
        if (manager.state.get() == ManagerState.STOP_FAILED
                || manager.shutdownCompleted.getCount() == 0L) {
            manager.shutdownCompleted = new CountDownLatch(1);
        }
        manager.state.set(ManagerState.SHUTTING_DOWN);
        manager.shutdownOwner = null;
    }

    private void dispatchLifecycleShutdown(boolean synchronousFallback) {
        try {
            Thread thread = new NamedThreadFactory(
                    "smart-lifecycle-stop-", manager.threadFactory).newThread(() -> {
                try {
                    shutdown();
                } catch (Throwable failure) {
                    LOGGER.error("asynchronous smart thread pool shutdown failed", failure);
                    if (failure instanceof Error) {
                        throw (Error) failure;
                    }
                }
            });
            thread.start();
        } catch (Throwable dispatchFailure) {
            LOGGER.error("failed to dispatch asynchronous smart thread pool shutdown",
                    dispatchFailure);
            if (synchronousFallback) {
                shutdown();
            } else {
                publishStopFailed();
            }
        }
    }

    private void publishTerminationAndCallbacks() {
        Throwable fatal = null;
        while (true) {
            Runnable callback;
            synchronized (manager.lifecycleMonitor) {
                if (stopCallbacks.isEmpty()) {
                    manager.state.set(ManagerState.TERMINATED);
                    manager.shutdownOwner = null;
                    lifecycleShutdownDispatching = false;
                    manager.shutdownCompleted.countDown();
                    break;
                }
                callback = stopCallbacks.remove(0);
            }
            try {
                callback.run();
            } catch (Throwable failure) {
                LOGGER.warn("Spring lifecycle stop callback failed", failure);
                if (fatal == null && (failure instanceof ThreadDeath
                        || failure instanceof VirtualMachineError)) {
                    fatal = failure;
                }
            }
        }
        if (fatal instanceof Error) {
            throw (Error) fatal;
        }
    }

    private void publishStopFailed() {
        synchronized (manager.lifecycleMonitor) {
            manager.state.set(ManagerState.STOP_FAILED);
            manager.shutdownOwner = null;
            lifecycleShutdownDispatching = false;
            manager.shutdownCompleted.countDown();
        }
    }

    private void invokeCallback(Runnable callback) {
        try {
            callback.run();
        } catch (Throwable failure) {
            LOGGER.warn("Spring lifecycle stop callback failed", failure);
            if (failure instanceof Error) {
                throw (Error) failure;
            }
        }
    }

    private void resetTerminatedGeneration() {
        manager.lingeringExecutors = Collections.emptyList();
        manager.shutdownCompleted = new CountDownLatch(1);
        manager.pools = Collections.emptyMap();
        manager.timeoutScheduler = null;
        manager.recoveryScheduler = null;
        manager.recoveryMonitorFuture = null;
        manager.timeoutSentinelFuture = null;
        manager.core.completionExecutor = null;
        manager.core.timeoutRecovery = null;
        manager.core.completionRecovery = null;
        manager.recoveryMonitorUnhealthy = false;
        manager.state.set(ManagerState.NEW);
    }

    private void shutdownCreatedExecutors(ScheduledThreadPoolExecutor timeout,
                                          ThreadPoolExecutor completion,
                                          Map<String, PoolRuntime> built,
                                          ScheduledExecutorService recovery,
                                          boolean recoveryOwned) {
        if (completion != null) {
            completion.shutdownNow();
        }
        if (timeout != null) {
            timeout.shutdownNow();
        }
        for (PoolRuntime runtime : built.values()) {
            runtime.executor.shutdownNow();
        }
        if (recoveryOwned && recovery != null) {
            recovery.shutdownNow();
        }
    }

    private List<ThreadPoolExecutor> businessExecutors() {
        List<ThreadPoolExecutor> result = new ArrayList<ThreadPoolExecutor>(manager.pools.size());
        for (PoolRuntime runtime : manager.pools.values()) {
            if (!result.contains(runtime.executor)) {
                result.add(runtime.executor);
            }
        }
        return result;
    }

    private long shortDeadline() {
        return ManagerUtils.deadlineAfterMillis(Math.max(1L, manager.shutdownAwaitMillis / 5));
    }

    private static void cancelMonitor(java.util.concurrent.Future<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    private static boolean monitorTerminal(java.util.concurrent.Future<?> future) {
        return future == null || future.isCancelled() || future.isDone();
    }

    private void awaitShutdownCompleted(CountDownLatch barrier) {
        if (barrier == null) {
            return;
        }
        boolean interrupted = false;
        try {
            long waitMillis = Math.max(1L, manager.shutdownAwaitMillis + FOLLOWER_GRACE_MILLIS);
            try {
                barrier.await(waitMillis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void awaitExecutors(List<ThreadPoolExecutor> executors, long deadlineNanos) {
        for (ThreadPoolExecutor executor : executors) {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0L) {
                break;
            }
            try {
                executor.awaitTermination(remaining, TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void awaitActiveSubmissions(long deadlineNanos) {
        synchronized (manager.lifecycleMonitor) {
            while (manager.activeSubmissions.get() > 0) {
                long remaining = deadlineNanos - System.nanoTime();
                if (remaining <= 0L) {
                    LOGGER.warn("smart thread pool shutdown deadline reached with active submissions={}",
                            manager.activeSubmissions.get());
                    return;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(manager.lifecycleMonitor, remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
