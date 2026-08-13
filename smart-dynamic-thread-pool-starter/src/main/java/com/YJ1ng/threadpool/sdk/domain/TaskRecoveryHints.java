package com.YJ1ng.threadpool.sdk.domain;

/** 任务恢复提示；未知任务默认采用最保守策略。 */
public record TaskRecoveryHints(
        String taskType,
        String downstream,
        TaskPriority priority,
        boolean idempotent,
        boolean safeToCancelWhileQueued,
        boolean safeToInterruptWhenRunning) {

    public TaskRecoveryHints {
        priority = priority == null ? TaskPriority.NORMAL : priority;
    }

    public static TaskRecoveryHints conservative() {
        return new TaskRecoveryHints("unknown", null, TaskPriority.NORMAL, false, false, false);
    }
}
