package com.YJ1ng.threadpool.sdk.domain;

/** 运行任务脱敏摘要，不暴露内部 TaskHandle 或业务 Key 原值。 */
public record RunningTaskSnapshot(
        String poolName,
        String taskKeyHash,
        String taskName,
        String taskType,
        String downstream,
        TaskPriority priority,
        String state,
        String outcome,
        long queuedMillis,
        long runningMillis,
        long workerThreadId,
        String workerThreadName,
        String stackSignature,
        TaskRecoveryHints recoveryHints) {
}
