package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.TaskState;

import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 单个任务的内部句柄，同时关联工作任务、超时 Future 和对外结果 Future。
 * 原子状态保证「开始执行」和「排队取消」只有一方成功；cleanupDone 保证资源只释放一次。
 */
final class TaskHandle<T> {

    final PoolRuntime runtime;
    final String poolName;
    final String taskName;
    final String businessTaskKey;
    final TaskIdentity internalTaskKey;

    private volatile TaskResultFuture<T> resultFuture;

    private final AtomicReference<Future<?>> workerTask = new AtomicReference<Future<?>>();
    private final AtomicReference<ScheduledFuture<?>> timeoutFuture =
            new AtomicReference<ScheduledFuture<?>>();
    private final AtomicReference<TaskState> state =
            new AtomicReference<TaskState>(TaskState.QUEUED);
    private final AtomicReference<TaskOutcome> outcome =
            new AtomicReference<TaskOutcome>(TaskOutcome.PENDING);
    private final AtomicBoolean cleanupDone = new AtomicBoolean(false);
    /** 直接保存本任务取得的许可对象，只归还给原线程池。 */
    private final AtomicReference<Semaphore> completionPermit = new AtomicReference<Semaphore>();
    /** 正在执行本任务的业务工作线程，用于中断。 */
    private volatile Thread workerThread;

    TaskHandle(PoolRuntime runtime,
               String poolName,
               String taskName,
               String businessTaskKey,
               TaskIdentity internalTaskKey) {
        this.runtime = runtime;
        this.poolName = poolName;
        this.taskName = taskName;
        this.businessTaskKey = businessTaskKey;
        this.internalTaskKey = internalTaskKey;
    }

    TaskResultFuture<T> getResultFuture() {
        return resultFuture;
    }

    void setResultFuture(TaskResultFuture<T> resultFuture) {
        this.resultFuture = resultFuture;
    }

    boolean tryStart() {
        return state.compareAndSet(TaskState.QUEUED, TaskState.RUNNING);
    }

    boolean tryCancelQueued() {
        return state.compareAndSet(TaskState.QUEUED, TaskState.CANCELLED);
    }

    void markFinished() {
        state.set(TaskState.FINISHED);
    }

    boolean isFinished() {
        return state.get() == TaskState.FINISHED;
    }

    TaskState getState() {
        return state.get();
    }

    boolean claimOutcome(TaskOutcome target) {
        return outcome.compareAndSet(TaskOutcome.PENDING, target);
    }

    TaskOutcome getOutcome() {
        return outcome.get();
    }

    boolean markCleanupDone() {
        return cleanupDone.compareAndSet(false, true);
    }

    boolean isCleanupDone() {
        return cleanupDone.get();
    }

    void setWorkerTask(Future<?> task) {
        workerTask.set(task);
    }

    Future<?> getWorkerTask() {
        return workerTask.get();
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

    void setTimeoutFuture(ScheduledFuture<?> future) {
        timeoutFuture.set(future);
        // 解决「业务先完成、超时 Future 后赋值」的竞态，避免遗留无用定时任务。
        if (cleanupDone.get() || outcome.get() != TaskOutcome.PENDING) {
            future.cancel(false);
        }
    }

    void cancelTimeout() {
        ScheduledFuture<?> future = timeoutFuture.getAndSet(null);
        if (future != null) {
            future.cancel(false);
        }
    }

    void setCompletionPermit(Semaphore permit) {
        completionPermit.set(permit);
    }

    void releaseCompletionPermit() {
        Semaphore permit = completionPermit.getAndSet(null);
        if (permit != null) {
            permit.release();
        }
    }
}
