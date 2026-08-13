package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

/** 一个线程池的单次采样；累计计数在控制面按窗口转换为增量。 */
public record PoolSample(
        String application,
        String instanceId,
        String poolName,
        long sequence,
        Instant sampledAt,
        int coreSize,
        int maxSize,
        int poolSize,
        int activeCount,
        int queueSize,
        int queueCapacity,
        int completionCapacity,
        int completionAvailablePermits,
        long acceptedTotal,
        long rejectedTotal,
        long failedTotal,
        long timedOutTotal,
        long completedTotal,
        String recoveryState,
        long configVersion,
        AdmissionMode admissionMode) {
}
