package com.YJ1ng.threadpool.sdk.service.impl.context;

import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;

/** 任务等待方向与结果发布线程的轻量身份上下文。 */
public final class TaskExecutionContexts {

    private static final ThreadLocal<TaskContext> TASK = new ThreadLocal<TaskContext>();
    private static final ThreadLocal<Boolean> COMPLETION = new ThreadLocal<Boolean>();

    private TaskExecutionContexts() {
    }

    public static TaskContext currentTask() {
        return TASK.get();
    }

    public static TaskContext enterTask(Object generationIdentity,
                                        String poolName,
                                        ChildTaskScope childScope) {
        TaskContext previous = TASK.get();
        TASK.set(new TaskContext(generationIdentity, poolName, childScope));
        return previous;
    }

    public static void restoreTask(TaskContext previous) {
        if (previous == null) {
            TASK.remove();
        } else {
            TASK.set(previous);
        }
    }

    public static Boolean enterCompletion() {
        Boolean previous = COMPLETION.get();
        COMPLETION.set(Boolean.TRUE);
        return previous;
    }

    public static void restoreCompletion(Boolean previous) {
        if (previous == null) {
            COMPLETION.remove();
        } else {
            COMPLETION.set(previous);
        }
    }

    public static boolean isCompletionThread() {
        return Boolean.TRUE.equals(COMPLETION.get());
    }

    public static final class TaskContext {
        private final Object generationIdentity;
        private final String poolName;
        private final ChildTaskScope childScope;

        private TaskContext(Object generationIdentity, String poolName, ChildTaskScope childScope) {
            this.generationIdentity = generationIdentity;
            this.poolName = poolName;
            this.childScope = childScope;
        }

        public boolean belongsTo(Object candidateGenerationIdentity) {
            return generationIdentity == candidateGenerationIdentity;
        }

        public ChildTaskScope getChildScope() {
            return childScope;
        }

        public boolean canWaitFor(Object candidateGenerationIdentity,
                                  String targetPool,
                                  TaskRelationshipPolicy policy) {
            return belongsTo(candidateGenerationIdentity)
                    && policy.allowsWait(poolName, targetPool);
        }

        public String getPoolName() {
            return poolName;
        }
    }
}
