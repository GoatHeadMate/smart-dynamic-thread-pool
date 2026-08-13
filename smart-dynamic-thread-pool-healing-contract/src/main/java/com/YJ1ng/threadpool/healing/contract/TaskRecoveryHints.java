package com.YJ1ng.threadpool.healing.contract;

/** 由业务提交方声明的任务恢复属性；未知值必须采用最保守默认值。 */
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
