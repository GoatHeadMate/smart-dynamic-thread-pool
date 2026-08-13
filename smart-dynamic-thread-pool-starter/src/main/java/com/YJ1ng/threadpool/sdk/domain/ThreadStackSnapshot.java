package com.YJ1ng.threadpool.sdk.domain;

import java.util.List;

/** 指定业务池工作线程的受限栈摘要。 */
public record ThreadStackSnapshot(
        long threadId,
        String threadName,
        String threadState,
        long cpuTimeNanos,
        long blockedCount,
        long waitedCount,
        String stackSignature,
        List<String> frames) {
    public ThreadStackSnapshot {
        frames = frames == null ? List.of() : List.copyOf(frames);
    }
}
