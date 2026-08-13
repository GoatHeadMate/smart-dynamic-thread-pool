package com.YJ1ng.threadpool.healing.probe.collector;

import com.YJ1ng.threadpool.healing.contract.JvmHealthSnapshot;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.ThreadMXBean;
import java.time.Instant;

/** 只采集 MXBean 的资源摘要，不在探针线程中执行堆转储或全量线程转储。 */
public final class JvmHealthCollector {

    public JvmHealthSnapshot collect(Instant sampledAt) {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memory.getHeapMemoryUsage();
        MemoryUsage nonHeap = memory.getNonHeapMemoryUsage();
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();

        long gcCount = 0L;
        long gcTime = 0L;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector.getCollectionCount() >= 0L) {
                gcCount += collector.getCollectionCount();
            }
            if (collector.getCollectionTime() >= 0L) {
                gcTime += collector.getCollectionTime();
            }
        }

        double processCpu = -1.0d;
        double systemCpu = -1.0d;
        OperatingSystemMXBean operatingSystem = ManagementFactory.getOperatingSystemMXBean();
        if (operatingSystem instanceof com.sun.management.OperatingSystemMXBean extended) {
            processCpu = extended.getProcessCpuLoad();
            systemCpu = extended.getCpuLoad();
        }

        return new JvmHealthSnapshot(
                sampledAt,
                processCpu,
                systemCpu,
                used(heap),
                committed(heap),
                max(heap),
                used(nonHeap),
                threads.getThreadCount(),
                threads.getDaemonThreadCount(),
                threads.getPeakThreadCount(),
                threads.getTotalStartedThreadCount(),
                gcCount,
                gcTime,
                Runtime.getRuntime().availableProcessors());
    }

    private static long used(MemoryUsage usage) {
        return usage == null ? -1L : usage.getUsed();
    }

    private static long committed(MemoryUsage usage) {
        return usage == null ? -1L : usage.getCommitted();
    }

    private static long max(MemoryUsage usage) {
        return usage == null ? -1L : usage.getMax();
    }
}
