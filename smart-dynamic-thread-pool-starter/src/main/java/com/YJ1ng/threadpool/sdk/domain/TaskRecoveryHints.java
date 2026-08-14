package com.YJ1ng.threadpool.sdk.domain;

/** 任务恢复提示；未知任务默认采用最保守策略。 */
public record TaskRecoveryHints(
        String taskType,
        String downstream,
        TaskPriority priority,
        boolean idempotent,
        boolean safeToCancelWhileQueued,
        boolean safeToInterruptWhenRunning) {

    /** 任务提交未声明自愈提示时复用的默认值；不可变且不会被任务间共享修改。 */
    public static final TaskRecoveryHints DEFAULT_OPTIONS =
            new TaskRecoveryHints(null, null, TaskPriority.NORMAL, false, false, false);

    /** 内部调用传入null时使用的保守值，保留“未知任务”诊断语义。 */
    public static final TaskRecoveryHints CONSERVATIVE =
            new TaskRecoveryHints("unknown", null, TaskPriority.NORMAL, false, false, false);

    public TaskRecoveryHints {
        priority = priority == null ? TaskPriority.NORMAL : priority;
    }

    public static TaskRecoveryHints conservative() {
        return CONSERVATIVE;
    }
}
