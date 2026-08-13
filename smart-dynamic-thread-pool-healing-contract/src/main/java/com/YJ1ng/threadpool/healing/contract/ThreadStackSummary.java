package com.YJ1ng.threadpool.healing.contract;

import java.util.List;

public record ThreadStackSummary(
        long threadId,
        String threadName,
        String threadState,
        long cpuTimeNanos,
        long blockedCount,
        long waitedCount,
        String stackSignature,
        List<String> frames) {
    public ThreadStackSummary {
        frames = frames == null ? List.of() : List.copyOf(frames);
    }
}
