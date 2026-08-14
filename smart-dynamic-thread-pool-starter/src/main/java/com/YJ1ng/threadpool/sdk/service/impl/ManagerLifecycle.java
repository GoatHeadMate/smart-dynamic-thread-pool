package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.common.ManagerConstants;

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

/** 管理器生命周期：初始化全部执行器，以及多阶段优雅停机。 */
final class ManagerLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManagerLifecycle.class);

    private final DynamicThreadPoolManagerImpl manager;

    ManagerLifecycle(DynamicThreadPoolManagerImpl manager) {
        this.manager = manager;
    }

    void initialize() {
        synchronized (manager.lifecycleMonitor) {
            ManagerState current = manager.state.get();
            if (current == ManagerState.RUNNING
                    || current == ManagerState.SHUTTING_DOWN) {
                return;
            }
            if (current == ManagerState.TERMINATED) {
                for (ThreadPoolExecutor lingering : manager.lingeringExecutors) {
                    if (!lingering.isTerminated()) {
                        throw new IllegalStateException(
                                "previous smart thread pool generation is still alive: "
                                        + lingering.getClass().getSimpleName());
                    }
                }
                manager.lingeringExecutors = Collections.emptyList();
                manager.shutdownCompleted = new CountDownLatch(1);
                manager.pools = Collections.emptyMap();
                manager.timeoutScheduler = null;
                manager.recoveryScheduler = null;
                manager.recoveryMonitorFuture = null;
                manager.core.completionExecutor = null;
                manager.core.timeoutRecovery = null;
                manager.core.completionRecovery = null;
                manager.state.set(ManagerState.NEW);
            }
            PoolFactory.validate(manager.poolDefinitions, manager.timeoutSchedulerThreads,
                    manager.shutdownAwaitMillis, manager.requestedCompletionCapacity);
            int completionCapacity = PoolFactory.computeCompletionCapacity(
                    manager.poolDefinitions, manager.requestedCompletionCapacity);
            Map<String, Integer> quotas = PoolFactory.computeQuotas(manager.poolDefinitions, completionCapacity);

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
                        manager.resizableQueueImplementation));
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
                manager.recoveryMonitorFuture = recovery.scheduleWithFixedDelay(
                        this::runRecoveryPass,
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        ManagerConstants.RECOVERY_INTERVAL_MILLIS,
                        TimeUnit.MILLISECONDS);
            } catch (RuntimeException failure) {
                shutdownCreatedExecutors(timeout, completion, built, recovery, recoveryOwned);
                throw failure;
            }

            manager.state.set(ManagerState.RUNNING);
            LOGGER.info("smart thread pool manager started: pools={}, completionCapacity={}, timeoutSchedulerThreads={}",
                    built.keySet(), completionCapacity, manager.timeoutSchedulerThreads);
        }
    }

    void shutdown() {
        CountDownLatch barrier = null;
        boolean leader = false;
        synchronized (manager.lifecycleMonitor) {
            if (manager.state.get() == ManagerState.TERMINATED) {
                return;
            }
            if (manager.state.get() == ManagerState.SHUTTING_DOWN) {
                if (Thread.currentThread() == manager.shutdownOwner) {
                    return;
                }
                barrier = manager.shutdownCompleted;
            } else {
                manager.state.set(ManagerState.SHUTTING_DOWN);
                manager.shutdownOwner = Thread.currentThread();
                leader = true;
            }
        }
        if (!leader) {
            awaitShutdownCompleted(barrier);
            return;
        }

        try {
            LOGGER.info("smart thread pool manager shutting down, runningTasks={}",
                    manager.core.runningTasks.size());
            if (manager.recoveryMonitorFuture != null) {
                manager.recoveryMonitorFuture.cancel(false);
            }

            long gracefulDeadline = ManagerUtils.deadlineAfterMillis(manager.shutdownAwaitMillis);
            awaitActiveSubmissions(gracefulDeadline);
            List<ThreadPoolExecutor> businessExecutors = new ArrayList<ThreadPoolExecutor>(manager.pools.size());
            for (PoolRuntime runtime : manager.pools.values()) {
                businessExecutors.add(runtime.executor);
                runtime.executor.shutdown();
            }
            awaitExecutors(businessExecutors, gracefulDeadline);
            for (ThreadPoolExecutor executor : businessExecutors) {
                if (!executor.isTerminated()) {
                    executor.shutdownNow();
                }
            }
            awaitExecutors(businessExecutors,
                    ManagerUtils.deadlineAfterMillis(Math.max(1L, manager.shutdownAwaitMillis / 5)));

            manager.publisher.cancelTrackedTasks();

            if (manager.timeoutScheduler != null) {
                manager.timeoutScheduler.shutdownNow();
            }
            List<ThreadPoolExecutor> forcedExecutors = new ArrayList<ThreadPoolExecutor>(businessExecutors);
            if (manager.timeoutScheduler != null) {
                forcedExecutors.add(manager.timeoutScheduler);
            }
            if (manager.recoveryScheduler instanceof ThreadPoolExecutor
                    && manager.recoverySchedulerOwned) {
                ((ThreadPoolExecutor) manager.recoveryScheduler).shutdownNow();
                forcedExecutors.add((ThreadPoolExecutor) manager.recoveryScheduler);
            }
            awaitExecutors(forcedExecutors,
                    ManagerUtils.deadlineAfterMillis(Math.max(1L, manager.shutdownAwaitMillis / 5)));
            ThreadPoolExecutor completion = manager.core.completionExecutor;
            if (completion != null) {
                completion.shutdown();
                awaitExecutors(Collections.singletonList(completion),
                        ManagerUtils.deadlineAfterMillis(manager.shutdownAwaitMillis / 5));
                if (!completion.isTerminated()) {
                    manager.publisher.abandonDroppedCompletions(completion.shutdownNow());
                    awaitExecutors(Collections.singletonList(completion),
                            ManagerUtils.deadlineAfterMillis(Math.max(1L, manager.shutdownAwaitMillis / 5)));
                }
            }
            manager.core.timeoutRecovery = null;
            manager.core.completionRecovery = null;
            List<ThreadPoolExecutor> lingering = new ArrayList<ThreadPoolExecutor>();
            lingering.addAll(businessExecutors);
            if (manager.timeoutScheduler != null) {
                lingering.add(manager.timeoutScheduler);
            }
            if (manager.recoveryScheduler instanceof ThreadPoolExecutor
                    && manager.recoverySchedulerOwned) {
                lingering.add((ThreadPoolExecutor) manager.recoveryScheduler);
            }
            if (completion != null) {
                lingering.add(completion);
            }
            List<ThreadPoolExecutor> alive = new ArrayList<ThreadPoolExecutor>();
            for (ThreadPoolExecutor executor : lingering) {
                if (!executor.isTerminated() && !alive.contains(executor)) {
                    alive.add(executor);
                }
            }
            manager.lingeringExecutors = Collections.unmodifiableList(alive);
            LOGGER.info("smart thread pool manager stopped");
        } finally {
            synchronized (manager.lifecycleMonitor) {
                manager.state.set(ManagerState.TERMINATED);
                manager.shutdownOwner = null;
                manager.shutdownCompleted.countDown();
            }
        }
    }

    boolean isRunning() {
        return manager.state.get() == ManagerState.RUNNING;
    }

    private void runRecoveryPass() {
        if (manager.state.get() != ManagerState.RUNNING) {
            return;
        }
        for (PoolRuntime runtime : manager.pools.values()) {
            attemptRecovery(runtime.recovery);
        }
        attemptRecovery(manager.core.timeoutRecovery);
        attemptRecovery(manager.core.completionRecovery);
    }

    private void attemptRecovery(ExecutorRecovery recovery) {
        if (recovery == null) {
            return;
        }
        try {
            recovery.attemptRecovery();
        } catch (Throwable failure) {
            LOGGER.warn("smart executor recovery pass isolated failure: {}", failure.toString());
        }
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

    private void awaitShutdownCompleted(CountDownLatch barrier) {
        boolean interrupted = false;
        while (true) {
            try {
                barrier.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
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
