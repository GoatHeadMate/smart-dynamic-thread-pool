package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

/** 由标准 MXBean 采集的 JVM 资源摘要。未知数值使用负数而不是伪造 0。 */
public record JvmHealthSnapshot(
        Instant sampledAt,
        double processCpuLoad,
        double systemCpuLoad,
        long heapUsedBytes,
        long heapCommittedBytes,
        long heapMaxBytes,
        long nonHeapUsedBytes,
        int liveThreadCount,
        int daemonThreadCount,
        int peakThreadCount,
        long totalStartedThreadCount,
        long gcCollectionCount,
        long gcCollectionTimeMillis,
        int availableProcessors) {
}
