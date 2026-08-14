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
        AdmissionMode admissionMode,
        String queueType,
        boolean queueResizable) {

    /**
     * Backward-compatible constructor for samples produced before queue
     * capabilities were added. Missing capability metadata is displayed as
     * the historical RESIZABLE behavior until a live node reports otherwise.
     */
    public PoolSample(String application,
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
        this(application, instanceId, poolName, sequence, sampledAt, coreSize, maxSize,
                poolSize, activeCount, queueSize, queueCapacity, completionCapacity,
                completionAvailablePermits, acceptedTotal, rejectedTotal, failedTotal,
                timedOutTotal, completedTotal, recoveryState, configVersion, admissionMode,
                "RESIZABLE", true);
    }

    public PoolSample {
        if (queueType == null || queueType.isBlank()) {
            queueType = "RESIZABLE";
            queueResizable = true;
        } else if ("RESIZABLE".equalsIgnoreCase(queueType)) {
            queueType = "RESIZABLE";
            queueResizable = true;
        } else if ("ARRAY".equalsIgnoreCase(queueType)) {
            queueType = "ARRAY";
            queueResizable = false;
        } else if ("SYNCHRONOUS".equalsIgnoreCase(queueType)) {
            queueType = "SYNCHRONOUS";
            queueResizable = false;
        } else {
            // Unknown capability metadata must fail closed; only the explicitly
            // missing field retains the historical RESIZABLE compatibility rule.
            queueResizable = false;
        }
    }
}
