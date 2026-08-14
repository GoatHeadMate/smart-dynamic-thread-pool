package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.domain.AdmissionMode;
import com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单个命名线程池的内部运行状态和累计指标。
 */
final class PoolRuntime {

    final String poolName;
    final String threadNamePrefix;
    volatile long defaultTimeoutMillis;
    final ThreadPoolExecutor executor;
    final ExecutorRecovery recovery;
    /** 本池独占的结果发布许可，防止一个业务池挤占其他池的全部完成容量。 */
    final Semaphore completionPermits;
    final int completionCapacity;
    final AtomicLong acceptedTaskCount = new AtomicLong();
    final AtomicLong rejectedTaskCount = new AtomicLong();
    final AtomicLong failedTaskCount = new AtomicLong();
    final AtomicLong timedOutTaskCount = new AtomicLong();
    final AtomicLong configVersion = new AtomicLong(1L);
    volatile AdmissionMode admissionMode = AdmissionMode.NORMAL;
    volatile int baselineCoreSize;
    volatile int baselineMaxSize;
    volatile int baselineQueueCapacity;
    volatile long baselineDefaultTimeoutMillis;
    volatile long temporaryResizeExpiresAtMillis;

    PoolRuntime(String poolName,
                long defaultTimeoutMillis,
                ThreadPoolExecutor executor,
                ExecutorRecovery recovery,
                int completionCapacity) {
        this(poolName, defaultTimeoutMillis, executor, recovery, completionCapacity, null);
    }

    PoolRuntime(String poolName,
                long defaultTimeoutMillis,
                ThreadPoolExecutor executor,
                ExecutorRecovery recovery,
                int completionCapacity,
                String threadNamePrefix) {
        this.poolName = poolName;
        this.threadNamePrefix = threadNamePrefix;
        this.defaultTimeoutMillis = defaultTimeoutMillis;
        this.executor = executor;
        this.recovery = recovery;
        this.completionCapacity = completionCapacity;
        this.completionPermits = new Semaphore(completionCapacity);
        this.baselineCoreSize = executor.getCorePoolSize();
        this.baselineMaxSize = executor.getMaximumPoolSize();
        this.baselineQueueCapacity = queueCapacity(executor);
        this.baselineDefaultTimeoutMillis = defaultTimeoutMillis;
    }

    private static int queueCapacity(ThreadPoolExecutor executor) {
        java.util.concurrent.BlockingQueue<Runnable> queue = executor.getQueue();
        queue = WorkQueueFactory.unwrap(queue);
        if (queue instanceof CapacityAdjustableQueue) {
            return ((CapacityAdjustableQueue) queue).getCapacity();
        }
        if (queue instanceof java.util.concurrent.SynchronousQueue) {
            return 0;
        }
        return queue.size() + queue.remainingCapacity();
    }
}
