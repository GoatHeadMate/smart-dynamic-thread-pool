package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.common.ManagerConstants;

import com.YJ1ng.threadpool.sdk.domain.CompletionSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;

/** 线程池的查询、快照与运行时动态调整。 */
final class PoolQuerySupport {

    private final DynamicThreadPoolManagerImpl manager;

    PoolQuerySupport(DynamicThreadPoolManagerImpl manager) {
        this.manager = manager;
    }

    boolean cancel(String poolName, String taskKey, boolean mayInterruptIfRunning) {
        String normalizedPoolName = ManagerUtils.normalizePoolName(poolName);
        if (manager.pools.get(normalizedPoolName) == null) {
            throw new IllegalArgumentException("smart thread pool does not exist: " + normalizedPoolName);
        }
        String normalizedTaskKey = ManagerUtils.trimToNull(taskKey);
        if (normalizedTaskKey == null) {
            return false;
        }
        TaskHandle<?> handle = manager.core.runningTasks.get(
                new TaskIdentity(normalizedPoolName, normalizedTaskKey));
        if (handle == null) {
            return false;
        }
        return manager.taskEngine.cancelResultFuture(handle, mayInterruptIfRunning, true);
    }

    boolean isRunning(String poolName, String taskKey) {
        String normalizedTaskKey = ManagerUtils.trimToNull(taskKey);
        if (normalizedTaskKey == null) {
            return false;
        }
        return manager.core.runningTasks.containsKey(new TaskIdentity(
                ManagerUtils.normalizePoolName(poolName), normalizedTaskKey));
    }

    List<String> getPoolNames() {
        List<String> names = new ArrayList<String>(manager.pools.keySet());
        Collections.sort(names);
        return names;
    }

    PoolSnapshot getSnapshot(String poolName) {
        PoolRuntime runtime = manager.pools.get(ManagerUtils.normalizePoolName(poolName));
        if (runtime == null) {
            throw new IllegalArgumentException("smart thread pool does not exist: " + poolName);
        }
        return PoolFactory.buildSnapshot(runtime);
    }

    List<PoolSnapshot> getAllSnapshots() {
        List<String> names = getPoolNames();
        List<PoolSnapshot> snapshots = new ArrayList<PoolSnapshot>(names.size());
        for (String name : names) {
            snapshots.add(PoolFactory.buildSnapshot(manager.pools.get(name)));
        }
        return snapshots;
    }

    CompletionSnapshot getCompletionSnapshot() {
        ThreadPoolExecutor executor = manager.core.completionExecutor;
        int availablePermits = 0;
        for (PoolRuntime runtime : manager.pools.values()) {
            availablePermits += runtime.completionPermits.availablePermits();
        }
        if (executor == null) {
            return new CompletionSnapshot(0, 0, 0, 0, 0, availablePermits,
                    manager.core.completionHandoffRetryCount.get(),
                    manager.core.completionFallbackCount.get(),
                    manager.core.completionAbandonedCount.get(),
                    "UNAVAILABLE", 0L, 0L, 0L, 0,
                    manager.recoveryMonitorState());
        }
        ExecutorRecovery recovery = manager.core.completionRecovery;
        return new CompletionSnapshot(executor.getPoolSize(), executor.getMaximumPoolSize(),
                executor.getActiveCount(), executor.getQueue().size(),
                executor.getQueue().remainingCapacity(), availablePermits,
                manager.core.completionHandoffRetryCount.get(),
                manager.core.completionFallbackCount.get(),
                manager.core.completionAbandonedCount.get(),
                recovery == null ? "UNAVAILABLE" : recovery.stateName(),
                recovery == null ? 0L : recovery.getAttemptCount(),
                recovery == null ? 0L : recovery.getSuccessCount(),
                recovery == null ? 0L : recovery.getFailureCount(),
                recovery == null ? 0 : recovery.getConsecutiveFailures(),
                manager.recoveryMonitorState());
    }

    void updatePoolConfig(String poolName, int coreSize, int maxSize,
                          int queueCapacity, Long timeoutMillis) {
        String normalizedPoolName = ManagerUtils.normalizePoolName(poolName);
        PoolRuntime runtime = manager.pools.get(normalizedPoolName);
        if (runtime == null) {
            throw new IllegalArgumentException("smart thread pool does not exist: " + normalizedPoolName);
        }
        if (coreSize <= 0 || coreSize > ManagerConstants.MAX_POOL_THREADS) {
            throw new IllegalArgumentException("coreSize must be in (0, "
                    + ManagerConstants.MAX_POOL_THREADS + "]: " + normalizedPoolName);
        }
        if (maxSize < coreSize || maxSize > ManagerConstants.MAX_POOL_THREADS) {
            throw new IllegalArgumentException("maxSize must be in [coreSize, "
                    + ManagerConstants.MAX_POOL_THREADS + "]: " + normalizedPoolName);
        }
        if (queueCapacity < 0 || queueCapacity > ManagerConstants.MAX_QUEUE_CAPACITY) {
            throw new IllegalArgumentException("queueCapacity must be in [0, "
                    + ManagerConstants.MAX_QUEUE_CAPACITY + "]: " + normalizedPoolName);
        }
        if (timeoutMillis != null && timeoutMillis < 0L) {
            throw new IllegalArgumentException("timeoutMillis must be greater than or equal to zero: "
                    + normalizedPoolName);
        }

        ThreadPoolExecutor executor = runtime.executor;
        BlockingQueue<Runnable> queue = executor.getQueue();
        int currentQueueCapacity = WorkQueueFactory.capacity(queue);
        BlockingQueue<Runnable> underlyingQueue = WorkQueueFactory.unwrap(queue);
        CapacityAdjustableQueue adjustableQueue = underlyingQueue instanceof CapacityAdjustableQueue
                ? (CapacityAdjustableQueue) underlyingQueue : null;
        if (queueCapacity > 0 && adjustableQueue == null
                && queueCapacity != currentQueueCapacity) {
            throw new IllegalArgumentException("queue capacity cannot be changed for queue type: "
                    + queue.getClass().getSimpleName());
        }
        synchronized (runtime) {
            if (runtime.temporaryResizeExpiresAtMillis > 0L
                    && runtime.temporaryResizeExpiresAtMillis <= System.currentTimeMillis()) {
                runtime.temporaryResizeExpiresAtMillis = 0L;
            }
            int totalCore = 0;
            for (PoolRuntime candidate : manager.pools.values()) {
                totalCore += candidate == runtime ? coreSize : candidate.executor.getCorePoolSize();
            }
            if (totalCore > ManagerConstants.MAX_TOTAL_CORE_THREADS) {
                throw new IllegalArgumentException("total smart thread pool coreSize must not exceed "
                        + ManagerConstants.MAX_TOTAL_CORE_THREADS);
            }

            int originalMax = executor.getMaximumPoolSize();
            if (maxSize >= originalMax) {
                executor.setMaximumPoolSize(maxSize);
                executor.setCorePoolSize(coreSize);
            } else {
                executor.setCorePoolSize(coreSize);
                executor.setMaximumPoolSize(maxSize);
            }

            if (queueCapacity > 0 && adjustableQueue != null) {
                adjustableQueue.setCapacity(queueCapacity);
            }
            if (timeoutMillis != null) {
                runtime.defaultTimeoutMillis = timeoutMillis;
            }
            runtime.configVersion.incrementAndGet();
        }
    }

    boolean matchesConfigVersion(PoolRuntime runtime, long expectedConfigVersion) {
        return expectedConfigVersion < 0L
                || runtime.configVersion.get() == expectedConfigVersion;
    }

    void setAdmissionMode(PoolRuntime runtime, com.YJ1ng.threadpool.sdk.domain.AdmissionMode mode) {
        synchronized (runtime) {
            if (runtime.admissionMode != mode) {
                runtime.admissionMode = mode;
                runtime.configVersion.incrementAndGet();
            }
        }
    }

    void markTemporaryResize(PoolRuntime runtime, long expiresAtMillis) {
        synchronized (runtime) {
            runtime.temporaryResizeExpiresAtMillis = expiresAtMillis;
        }
    }

    void restoreBaseline(PoolRuntime runtime) {
        synchronized (runtime) {
            ThreadPoolExecutor executor = runtime.executor;
            int currentMax = executor.getMaximumPoolSize();
            int baselineMax = runtime.baselineMaxSize;
            if (baselineMax >= currentMax) {
                executor.setMaximumPoolSize(baselineMax);
                executor.setCorePoolSize(runtime.baselineCoreSize);
            } else {
                executor.setCorePoolSize(runtime.baselineCoreSize);
                executor.setMaximumPoolSize(baselineMax);
            }
            BlockingQueue<Runnable> queue = executor.getQueue();
            BlockingQueue<Runnable> underlyingQueue = WorkQueueFactory.unwrap(queue);
            if (runtime.baselineQueueCapacity > 0
                    && underlyingQueue instanceof CapacityAdjustableQueue) {
                ((CapacityAdjustableQueue) underlyingQueue)
                        .setCapacity(runtime.baselineQueueCapacity);
            }
            runtime.defaultTimeoutMillis = runtime.baselineDefaultTimeoutMillis;
            runtime.temporaryResizeExpiresAtMillis = 0L;
            runtime.configVersion.incrementAndGet();
        }
    }
}
