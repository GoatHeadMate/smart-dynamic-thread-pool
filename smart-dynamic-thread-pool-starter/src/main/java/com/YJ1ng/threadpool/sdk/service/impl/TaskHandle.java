package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.TaskState;
import com.YJ1ng.threadpool.sdk.domain.TaskRecoveryHints;
import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;
import com.YJ1ng.threadpool.sdk.service.impl.context.ChildTaskScope;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;

/**
 * 单个任务的内部句柄，同时关联工作任务、超时 Future 和对外结果 Future。
 * 原子状态保证「开始执行」和「排队取消」只有一方成功；cleanupDone 保证资源只释放一次。
 */
class TaskHandle<T> implements CancellationController, ChildTaskScope.ChildTask {

    private static final VarHandle TIMEOUT_FUTURE;
    private static final VarHandle STATE;
    private static final VarHandle OUTCOME;
    private static final VarHandle CLEANUP_DONE;
    private static final VarHandle COMPLETION_PERMIT;

    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            TIMEOUT_FUTURE = lookup.findVarHandle(
                    TaskHandle.class, "timeoutFuture", ScheduledFuture.class);
            STATE = lookup.findVarHandle(TaskHandle.class, "state", TaskState.class);
            OUTCOME = lookup.findVarHandle(TaskHandle.class, "outcome", TaskOutcome.class);
            CLEANUP_DONE = lookup.findVarHandle(TaskHandle.class, "cleanupDone", boolean.class);
            COMPLETION_PERMIT = lookup.findVarHandle(
                    TaskHandle.class, "completionPermit", Semaphore.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final TaskEngine taskEngine;
    final PoolRuntime runtime;
    final String poolName;
    final String taskName;
    final String businessTaskKey;
    final TaskIdentity internalTaskKey;
    final TaskRecoveryHints recoveryHints;
    final long submittedAtEpochMillis;
    final long submittedNanos;
    private volatile long startedNanos;
    private volatile long finishedNanos;
    private volatile long lastStateChangeNanos;

    private volatile TaskResultFuture<T> resultFuture;

    private volatile Future<?> workerTask;
    private volatile ScheduledFuture<?> timeoutFuture;
    private volatile TaskState state = TaskState.QUEUED;
    private volatile TaskOutcome outcome = TaskOutcome.PENDING;
    private volatile boolean cleanupDone;
    /** 直接保存本任务取得的许可对象，只归还给原线程池。 */
    private volatile Semaphore completionPermit;
    /** 正在执行本任务的业务工作线程，用于中断。 */
    private volatile Thread workerThread;

    TaskHandle(TaskEngine taskEngine,
               PoolRuntime runtime,
               String poolName,
               String taskName,
               String businessTaskKey,
               TaskIdentity internalTaskKey,
               TaskRecoveryHints recoveryHints) {
        this.taskEngine = taskEngine;
        this.runtime = runtime;
        this.poolName = poolName;
        this.taskName = taskName;
        this.businessTaskKey = businessTaskKey;
        this.internalTaskKey = internalTaskKey;
        this.recoveryHints = recoveryHints == null ? TaskRecoveryHints.conservative() : recoveryHints;
        this.submittedAtEpochMillis = System.currentTimeMillis();
        this.submittedNanos = System.nanoTime();
        this.lastStateChangeNanos = submittedNanos;
    }

    static <T> TaskHandle<T> create(TaskEngine taskEngine,
                                    PoolRuntime runtime,
                                    String poolName,
                                    String taskName,
                                    String businessTaskKey,
                                    TaskIdentity internalTaskKey,
                                    TaskRecoveryHints recoveryHints,
                                    Object ownerGenerationIdentity,
                                    TaskRelationshipPolicy relationshipPolicy,
                                    ChildTaskScope parentTaskScope) {
        if (relationshipPolicy != null && relationshipPolicy.requiresTaskContext()) {
            return new ScopedTaskHandle<T>(taskEngine, runtime, poolName, taskName,
                    businessTaskKey, internalTaskKey, recoveryHints,
                    ownerGenerationIdentity,
                    relationshipPolicy.isParentChildScopeEnabled()
                            ? new ChildTaskScope() : null,
                    parentTaskScope);
        }
        return new TaskHandle<T>(taskEngine, runtime, poolName, taskName,
                businessTaskKey, internalTaskKey, recoveryHints);
    }

    TaskResultFuture<T> getResultFuture() {
        return resultFuture;
    }

    void setResultFuture(TaskResultFuture<T> resultFuture) {
        this.resultFuture = resultFuture;
    }

    boolean tryStart() {
        boolean started = STATE.compareAndSet(this, TaskState.QUEUED, TaskState.RUNNING);
        if (started) {
            startedNanos = System.nanoTime();
            lastStateChangeNanos = startedNanos;
        }
        return started;
    }

    boolean tryCancelQueued() {
        boolean cancelled = STATE.compareAndSet(this, TaskState.QUEUED, TaskState.CANCELLED);
        if (cancelled) {
            finishedNanos = System.nanoTime();
            lastStateChangeNanos = finishedNanos;
        }
        return cancelled;
    }

    void markFinished() {
        state = TaskState.FINISHED;
        finishedNanos = System.nanoTime();
        lastStateChangeNanos = finishedNanos;
    }

    boolean isFinished() {
        return state == TaskState.FINISHED;
    }

    TaskState getState() {
        return state;
    }

    boolean claimOutcome(TaskOutcome target) {
        return OUTCOME.compareAndSet(this, TaskOutcome.PENDING, target);
    }

    TaskOutcome getOutcome() {
        return outcome;
    }

    boolean markCleanupDone() {
        return CLEANUP_DONE.compareAndSet(this, false, true);
    }

    boolean isCleanupDone() {
        return cleanupDone;
    }

    void setWorkerTask(Future<?> task) {
        workerTask = task;
    }

    Future<?> getWorkerTask() {
        return workerTask;
    }

    void setWorkerThread(Thread thread) {
        this.workerThread = thread;
    }

    void clearWorkerThread() {
        this.workerThread = null;
    }

    Thread getWorkerThread() {
        return workerThread;
    }

    long queuedMillis(long nowNanos) {
        long end = startedNanos == 0L ? nowNanos : startedNanos;
        return Math.max(0L, (end - submittedNanos) / 1_000_000L);
    }

    long runningMillis(long nowNanos) {
        if (startedNanos == 0L) {
            return 0L;
        }
        long end = finishedNanos == 0L ? nowNanos : finishedNanos;
        return Math.max(0L, (end - startedNanos) / 1_000_000L);
    }

    long getStartedNanos() { return startedNanos; }
    long getFinishedNanos() { return finishedNanos; }
    long getLastStateChangeNanos() { return lastStateChangeNanos; }

    void setTimeoutFuture(ScheduledFuture<?> future) {
        timeoutFuture = future;
        // 解决「业务先完成、超时 Future 后赋值」的竞态，避免遗留无用定时任务。
        if (cleanupDone || outcome != TaskOutcome.PENDING) {
            future.cancel(false);
        }
    }

    void cancelTimeout() {
        ScheduledFuture<?> future = (ScheduledFuture<?>) TIMEOUT_FUTURE.getAndSet(this, null);
        if (future != null) {
            future.cancel(false);
        }
    }

    void setCompletionPermit(Semaphore permit) {
        completionPermit = permit;
    }

    void releaseCompletionPermit() {
        Semaphore permit = (Semaphore) COMPLETION_PERMIT.getAndSet(this, null);
        if (permit != null) {
            permit.release();
        }
    }

    boolean registerWithParent() {
        return true;
    }

    void unregisterFromParent() {
    }

    void cancelChildren(boolean mayInterruptIfRunning) {
    }

    Object relationshipGenerationIdentity() { return null; }

    ChildTaskScope childTaskScope() { return null; }

    @Override
    public void cancelFromParent(boolean mayInterruptIfRunning) {
        resultFuture.cancelIsolated(mayInterruptIfRunning);
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning, boolean isolate) {
        return taskEngine.cancelResultFuture(this, mayInterruptIfRunning, isolate);
    }

    @Override
    public void finishCancellationPublication() {
        releaseCompletionPermit();
    }

    /** 只在显式启用父子作用域或等待保护时使用，不改变默认句柄布局。 */
    private static final class ScopedTaskHandle<T> extends TaskHandle<T> {
        final Object generationIdentity;
        final ChildTaskScope childTaskScope;
        final ChildTaskScope parentTaskScope;

        private ScopedTaskHandle(TaskEngine taskEngine,
                                 PoolRuntime runtime,
                                 String poolName,
                                 String taskName,
                                 String businessTaskKey,
                                 TaskIdentity internalTaskKey,
                                 TaskRecoveryHints recoveryHints,
                                 Object generationIdentity,
                                 ChildTaskScope childTaskScope,
                                 ChildTaskScope parentTaskScope) {
            super(taskEngine, runtime, poolName, taskName, businessTaskKey,
                    internalTaskKey, recoveryHints);
            this.generationIdentity = generationIdentity;
            this.childTaskScope = childTaskScope;
            this.parentTaskScope = parentTaskScope;
        }

        @Override
        boolean registerWithParent() {
            if (parentTaskScope == null) {
                return true;
            }
            boolean registered = parentTaskScope.register(this);
            if (registered && isCleanupDone()) {
                parentTaskScope.unregister(this);
            }
            return registered;
        }

        @Override
        void unregisterFromParent() {
            if (parentTaskScope != null) {
                parentTaskScope.unregister(this);
            }
        }

        @Override
        void cancelChildren(boolean mayInterruptIfRunning) {
            if (childTaskScope == null) {
                return;
            }
            for (ChildTaskScope.ChildTask child : childTaskScope.closeAndSnapshot()) {
                child.cancelFromParent(mayInterruptIfRunning);
            }
        }

        @Override Object relationshipGenerationIdentity() { return generationIdentity; }

        @Override ChildTaskScope childTaskScope() { return childTaskScope; }
    }
}
