package com.YJ1ng.threadpool.sdk.service.impl;

import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单个命名线程池的内部运行状态和累计指标。
 */
final class PoolRuntime {

    final String poolName;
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

    PoolRuntime(String poolName,
                long defaultTimeoutMillis,
                ThreadPoolExecutor executor,
                ExecutorRecovery recovery,
                int completionCapacity) {
        this.poolName = poolName;
        this.defaultTimeoutMillis = defaultTimeoutMillis;
        this.executor = executor;
        this.recovery = recovery;
        this.completionCapacity = completionCapacity;
        this.completionPermits = new Semaphore(completionCapacity);
    }
}
