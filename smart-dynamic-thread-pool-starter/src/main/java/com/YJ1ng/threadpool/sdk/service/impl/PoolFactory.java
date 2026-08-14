package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.common.NamedThreadFactory;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.common.ManagerConstants;
import com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue;
import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.service.impl.scheduler.ErrorPropagatingScheduledThreadPoolExecutor;
import com.YJ1ng.threadpool.sdk.service.impl.container.ManagedShutdownAwareBlockingQueue;

import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 线程池创建、配置校验、容量推导与快照构建。 */
final class PoolFactory {

    private static final Logger LOGGER = LoggerFactory.getLogger(PoolFactory.class);

    private PoolFactory() {
    }

    static void validate(List<PoolDefinition> definitions,
                         int timeoutSchedulerThreads,
                         long shutdownAwaitMillis,
                         int requestedCompletionCapacity) {
        if (timeoutSchedulerThreads <= 0 || timeoutSchedulerThreads > ManagerConstants.MAX_TIMEOUT_SCHEDULER_THREADS) {
            throw new IllegalArgumentException("timeoutSchedulerThreads must be in [1, "
                    + ManagerConstants.MAX_TIMEOUT_SCHEDULER_THREADS + "]");
        }
        if (shutdownAwaitMillis < 0L) {
            throw new IllegalArgumentException("shutdownAwaitMillis must be greater than or equal to zero");
        }
        if (requestedCompletionCapacity < 0
                || requestedCompletionCapacity > ManagerConstants.MAX_COMPLETION_CAPACITY) {
            throw new IllegalArgumentException("completionCapacity must be 0 or in [1, "
                    + ManagerConstants.MAX_COMPLETION_CAPACITY + "]");
        }
        if (requestedCompletionCapacity > 0
                && requestedCompletionCapacity < definitions.size()) {
            throw new IllegalArgumentException("completionCapacity must not be smaller than pool count: "
                    + requestedCompletionCapacity + " < " + definitions.size());
        }
        if (definitions.isEmpty()) {
            LOGGER.warn("no dynamic thread pools configured; manager will run with zero pools");
            return;
        }
        if (definitions.size() > ManagerConstants.MAX_COMPLETION_CAPACITY) {
            throw new IllegalArgumentException("smart thread pool count must not exceed "
                    + ManagerConstants.MAX_COMPLETION_CAPACITY);
        }
        Set<String> seen = new HashSet<String>();
        long totalCoreThreads = 0L;
        for (PoolDefinition def : definitions) {
            String name = ManagerUtils.normalizePoolName(def.name);
            if (!seen.add(name)) {
                throw new IllegalStateException("duplicate smart thread pool: " + name);
            }
            if (def.coreSize <= 0 || def.coreSize > ManagerConstants.MAX_POOL_THREADS) {
                throw new IllegalArgumentException("coreSize must be in (0, "
                        + ManagerConstants.MAX_POOL_THREADS + "]: " + name);
            }
            if (def.maxSize < def.coreSize || def.maxSize > ManagerConstants.MAX_POOL_THREADS) {
                throw new IllegalArgumentException("maxSize must be in [coreSize, "
                        + ManagerConstants.MAX_POOL_THREADS + "]: " + name);
            }
            if (def.queueCapacity < 0 || def.queueCapacity > ManagerConstants.MAX_QUEUE_CAPACITY) {
                throw new IllegalArgumentException("queueCapacity must be in [0, "
                        + ManagerConstants.MAX_QUEUE_CAPACITY + "]: " + name);
            }
            if (def.keepAliveSeconds < 0L) {
                throw new IllegalArgumentException("keepAliveSeconds must be greater than or equal to zero: " + name);
            }
            if (def.allowCoreThreadTimeout && def.keepAliveSeconds == 0L) {
                throw new IllegalArgumentException(
                        "keepAliveSeconds must be greater than zero when core thread timeout is enabled: " + name);
            }
            if (def.defaultTimeoutMillis < 0L) {
                throw new IllegalArgumentException("defaultTimeoutMillis must be greater than or equal to zero: " + name);
            }
            totalCoreThreads += def.coreSize;
            if (totalCoreThreads > ManagerConstants.MAX_TOTAL_CORE_THREADS) {
                throw new IllegalArgumentException("total smart thread pool coreSize must not exceed "
                        + ManagerConstants.MAX_TOTAL_CORE_THREADS);
            }
        }
    }

    static int computeCompletionCapacity(List<PoolDefinition> definitions,
                                         int requestedCompletionCapacity) {
        long capacity = 0L;
        for (PoolDefinition def : definitions) {
            capacity += (long) def.maxSize + Math.max(0, def.queueCapacity);
        }
        if (requestedCompletionCapacity > 0) {
            capacity = requestedCompletionCapacity;
        }
        capacity = Math.max(ManagerConstants.COMPLETION_CORE_THREADS, capacity);
        return (int) Math.min(ManagerConstants.MAX_COMPLETION_CAPACITY, capacity);
    }

    static Map<String, Integer> computeQuotas(List<PoolDefinition> definitions, int totalCapacity) {
        if (definitions.size() > totalCapacity) {
            throw new IllegalArgumentException("configured pool count exceeds completion capacity: "
                    + definitions.size() + " > " + totalCapacity);
        }
        Map<String, Integer> quotas = new LinkedHashMap<String, Integer>();
        for (PoolDefinition def : definitions) {
            quotas.put(ManagerUtils.normalizePoolName(def.name), 1);
        }
        int remaining = totalCapacity - definitions.size();
        while (remaining > 0) {
            boolean allocated = false;
            for (PoolDefinition def : definitions) {
                String name = ManagerUtils.normalizePoolName(def.name);
                int current = quotas.get(name);
                long desired = (long) def.maxSize + Math.max(0, def.queueCapacity);
                if (current >= desired) {
                    continue;
                }
                quotas.put(name, current + 1);
                remaining--;
                allocated = true;
                if (remaining == 0) {
                    break;
                }
            }
            if (!allocated) {
                break;
            }
        }
        return quotas;
    }

    static ScheduledThreadPoolExecutor createTimeoutScheduler(int threads, ThreadFactory threadFactory) {
        ScheduledThreadPoolExecutor scheduler = new ErrorPropagatingScheduledThreadPoolExecutor(
                threads, new NamedThreadFactory("smart-timeout-", threadFactory));
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.prestartAllCoreThreads();
        return scheduler;
    }

    static ThreadPoolExecutor createCompletionExecutor(int completionCapacity, ThreadFactory threadFactory) {
        EagerCompletionQueue queue = new EagerCompletionQueue(completionCapacity);
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                Math.min(ManagerConstants.COMPLETION_CORE_THREADS, completionCapacity),
                Math.min(ManagerConstants.COMPLETION_MAX_THREADS, completionCapacity),
                ManagerConstants.COMPLETION_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS,
                queue,
                new NamedThreadFactory("smart-completion-", threadFactory),
                new ThreadPoolExecutor.AbortPolicy());
        queue.setExecutor(executor);
        executor.prestartAllCoreThreads();
        return executor;
    }

    /** 完成任务优先触发扩容，达到最大线程数后才进入有界队列。 */
    private static final class EagerCompletionQueue extends ArrayBlockingQueue<Runnable> {
        private static final long serialVersionUID = 1L;
        private volatile ThreadPoolExecutor executor;

        private EagerCompletionQueue(int capacity) {
            super(capacity);
        }

        private void setExecutor(ThreadPoolExecutor executor) {
            this.executor = executor;
        }

        @Override
        public boolean offer(Runnable task) {
            ThreadPoolExecutor current = executor;
            if (current != null && !current.isShutdown()
                    && current.getPoolSize() < current.getMaximumPoolSize()) {
                return false;
            }
            return super.offer(task);
        }
    }

    static ScheduledThreadPoolExecutor createRecoveryScheduler(ThreadFactory threadFactory) {
        ScheduledThreadPoolExecutor scheduler = new ErrorPropagatingScheduledThreadPoolExecutor(
                1, new NamedThreadFactory("smart-recovery-", threadFactory));
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        scheduler.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        scheduler.prestartAllCoreThreads();
        return scheduler;
    }

    static Map<String, PoolRuntime> createPools(List<PoolDefinition> definitions,
                                                Map<String, Integer> quotas,
                                                ThreadFactory threadFactory) {
        return createPools(definitions, quotas, threadFactory, ResizableQueueImplementation.LOCKED);
    }

    static Map<String, PoolRuntime> createPools(List<PoolDefinition> definitions,
                                                Map<String, Integer> quotas,
                                                ThreadFactory threadFactory,
                                                ResizableQueueImplementation implementation) {
        return createPools(definitions, quotas, threadFactory, implementation, null);
    }

    static Map<String, PoolRuntime> createPools(List<PoolDefinition> definitions,
                                                Map<String, Integer> quotas,
                                                ThreadFactory threadFactory,
                                                ResizableQueueImplementation implementation,
                                                DynamicThreadPoolManagerImpl manager) {
        Map<String, PoolRuntime> built = new LinkedHashMap<String, PoolRuntime>();
        for (PoolDefinition def : definitions) {
            String name = ManagerUtils.normalizePoolName(def.name);
            Integer quota = quotas.get(name);
            built.put(name, createPool(def, quota == null ? 1 : quota, threadFactory,
                    implementation, manager));
        }
        return built;
    }

    static PoolRuntime createPool(PoolDefinition def, int completionCapacity, ThreadFactory threadFactory) {
        return createPool(def, completionCapacity, threadFactory, ResizableQueueImplementation.LOCKED);
    }

    static PoolRuntime createPool(PoolDefinition def, int completionCapacity,
                                  ThreadFactory threadFactory,
                                  ResizableQueueImplementation implementation) {
        return createPool(def, completionCapacity, threadFactory, implementation, null);
    }

    private static PoolRuntime createPool(PoolDefinition def, int completionCapacity,
                                          ThreadFactory threadFactory,
                                          ResizableQueueImplementation implementation,
                                          DynamicThreadPoolManagerImpl manager) {
        BlockingQueue<Runnable> queue = WorkQueueFactory.create(def, implementation);
        ManagedShutdownAwareBlockingQueue<Runnable> managedQueue = null;
        if (manager != null && manager.managedThreadShutdownProbe.isAvailable()) {
            managedQueue = new ManagedShutdownAwareBlockingQueue<Runnable>(queue,
                    () -> manager.observeManagedShutdown("business-queue-idle"));
            queue = managedQueue;
        }
        String prefix = ManagerUtils.trimToDefault(def.threadNamePrefix, "smart-" + def.name + "-");
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                def.coreSize,
                def.maxSize,
                def.keepAliveSeconds,
                TimeUnit.SECONDS,
                queue,
                new NamedThreadFactory(prefix, threadFactory),
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(def.allowCoreThreadTimeout);
        if (managedQueue != null) {
            managedQueue.attachOwner(executor);
        }
        executor.prestartAllCoreThreads();
        ExecutorRecovery recovery = new ExecutorRecovery("business executor " + def.name);
        recovery.attach(executor);
        return new PoolRuntime(def.name, def.defaultTimeoutMillis, executor, recovery,
                completionCapacity, prefix);
    }

    static PoolSnapshot buildSnapshot(PoolRuntime runtime) {
        ThreadPoolExecutor executor = runtime.executor;
        BlockingQueue<Runnable> queue = executor.getQueue();
        int queueCapacity;
        queueCapacity = WorkQueueFactory.capacity(queue);
        return new PoolSnapshot(runtime.poolName,
                executor.getCorePoolSize(),
                executor.getMaximumPoolSize(),
                executor.getPoolSize(),
                executor.getActiveCount(),
                WorkQueueFactory.typeName(queue),
                queue.size(),
                queueCapacity,
                queue.remainingCapacity(),
                runtime.completionCapacity,
                runtime.completionPermits.availablePermits(),
                executor.getCompletedTaskCount(),
                runtime.acceptedTaskCount.get(),
                runtime.rejectedTaskCount.get(),
                runtime.failedTaskCount.get(),
                runtime.timedOutTaskCount.get(),
                runtime.recovery.stateName(),
                runtime.recovery.getConsecutiveFailures(),
                runtime.recovery.getAttemptCount(),
                runtime.recovery.getSuccessCount(),
                runtime.recovery.getFailureCount());
    }
}
