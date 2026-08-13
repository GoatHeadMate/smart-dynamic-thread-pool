package com.YJ1ng.threadpool.healing.contract;

/** 脱敏后的运行任务摘要。业务 Key 只允许以哈希或外部不可逆标识出现。 */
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
