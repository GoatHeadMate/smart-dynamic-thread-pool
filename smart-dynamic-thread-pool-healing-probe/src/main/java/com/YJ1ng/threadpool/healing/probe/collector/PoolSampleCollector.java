package com.YJ1ng.threadpool.healing.probe.collector;

import com.YJ1ng.threadpool.healing.contract.AdmissionMode;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;
import com.YJ1ng.threadpool.sdk.domain.PoolHealingSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolDiagnostics;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** 将 starter 的本地快照转换成跨进程契约，避免探针依赖 starter 内部实现类。 */
public final class PoolSampleCollector {

    private final DynamicThreadPoolDiagnostics diagnostics;
    private final HealingProbeProperties properties;
    private final AtomicLong sequence = new AtomicLong();

    public PoolSampleCollector(DynamicThreadPoolDiagnostics diagnostics,
                               HealingProbeProperties properties) {
        this.diagnostics = diagnostics;
        this.properties = properties;
    }

    public List<PoolSample> collect(Instant sampledAt) {
        List<PoolSample> result = new ArrayList<>();
        for (PoolHealingSnapshot healingSnapshot : diagnostics.getHealingPoolSnapshots()) {
            PoolSnapshot snapshot = healingSnapshot.getPoolSnapshot();
            result.add(new PoolSample(
                    properties.getApplication(),
                    properties.getInstanceId(),
                    snapshot.getPoolName(),
                    sequence.incrementAndGet(),
                    sampledAt,
                    snapshot.getCorePoolSize(),
                    snapshot.getMaximumPoolSize(),
                    snapshot.getPoolSize(),
                    snapshot.getActiveCount(),
                    snapshot.getQueueSize(),
                    snapshot.getQueueCapacity(),
                    snapshot.getCompletionCapacity(),
                    snapshot.getCompletionAvailablePermits(),
                    snapshot.getAcceptedTaskCount(),
                    snapshot.getRejectedTaskCount(),
                    snapshot.getFailedTaskCount(),
                    snapshot.getTimedOutTaskCount(),
                    snapshot.getCompletedTaskCount(),
                    snapshot.getRecoveryState(),
                    healingSnapshot.getConfigVersion(),
                    toContractMode(healingSnapshot.getAdmissionMode()),
                    snapshot.getQueueType(),
                    snapshot.isQueueResizable()));
        }
        return List.copyOf(result);
    }

    private static AdmissionMode toContractMode(
            com.YJ1ng.threadpool.sdk.domain.AdmissionMode mode) {
        if (mode == null) {
            return AdmissionMode.NORMAL;
        }
        return AdmissionMode.valueOf(mode.name());
    }
}
