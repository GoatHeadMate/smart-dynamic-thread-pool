package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

public record DownstreamHealth(
        String dependencyName,
        boolean healthy,
        long latencyMillis,
        long failureCount,
        Instant sampledAt,
        String message) {
}
