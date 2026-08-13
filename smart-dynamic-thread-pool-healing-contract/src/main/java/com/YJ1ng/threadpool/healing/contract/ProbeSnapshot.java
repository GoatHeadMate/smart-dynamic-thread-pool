package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;
import java.util.List;

/** 一次探针采集结果；只包含可脱敏的运行摘要，不包含任务参数和业务 Key 原值。 */
public record ProbeSnapshot(
        String application,
        String instanceId,
        long sequence,
        Instant sampledAt,
        List<PoolSample> pools,
        JvmHealthSnapshot jvm,
        DeadlockReport deadlock,
        List<Incident> incidents) {

    public ProbeSnapshot {
        pools = pools == null ? List.of() : List.copyOf(pools);
        incidents = incidents == null ? List.of() : List.copyOf(incidents);
    }
}
