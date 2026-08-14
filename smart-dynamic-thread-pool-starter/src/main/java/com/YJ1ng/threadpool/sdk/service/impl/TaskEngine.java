package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.TaskState;
import com.YJ1ng.threadpool.sdk.service.enums.ManagedExecution;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.service.impl.context.TaskExecutionContexts;

import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;
import org.slf4j.MDC;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeoutException;

/** 业务任务的执行、超时与取消编排。 */
final class TaskEngine {

    private final DynamicThreadPoolManagerImpl manager;
    private final ManagerCore core;
    private final ResultPublisher publisher;

    TaskEngine(DynamicThreadPoolManagerImpl manager, ManagerCore core, ResultPublisher publisher) {
        this.manager = manager;
        this.core = core;
        this.publisher = publisher;
    }

    <T> void executeTask(PoolRuntime runtime, TaskHandle<T> handle,
                         Map<String, String> callerMdc, Callable<T> task) {
        ManagedExecution previous;
        try {
            previous = core.enterManagedExecution(ManagedExecution.WORKER);
        } catch (Throwable entryFailure) {
            handle.markFinished();
            publisher.finishHandle(handle);
            if (handle.claimOutcome(TaskOutcome.FAILURE)) {
                runtime.failedTaskCount.incrementAndGet();
                publisher.publishFailure(handle, entryFailure);
            }
            ManagerUtils.rethrowUnchecked(entryFailure);
            return;
        }
        handle.setWorkerThread(Thread.currentThread());
        TaskExecutionContexts.TaskContext previousTask = null;
        boolean taskContextEntered = false;
        try {
            if (manager.relationshipPolicy.requiresTaskContext()) {
                previousTask = TaskExecutionContexts.enterTask(
                        handle.relationshipGenerationIdentity(),
                        handle.poolName, handle.childTaskScope());
                taskContextEntered = true;
            }
            executeManagedTask(runtime, handle, callerMdc, task);
        } finally {
            if (taskContextEntered) {
                TaskExecutionContexts.restoreTask(previousTask);
            }
            handle.clearWorkerThread();
            core.restoreManagedExecution(previous);
        }
    }

    private <T> void executeManagedTask(PoolRuntime runtime, TaskHandle<T> handle,
                                        Map<String, String> callerMdc, Callable<T> task) {
        // 取消线程若先把 QUEUED 推进为 CANCELLED，工作线程不得再进入业务代码。
        if (!handle.tryStart()) {
            return;
        }

        if (manager.observeManagedShutdown("worker-before-task")) {
            handle.markFinished();
            publisher.finishHandle(handle);
            if (handle.claimOutcome(TaskOutcome.SHUTDOWN)) {
                publisher.publishFailure(handle,
                        new java.util.concurrent.CancellationException(
                                "container requested managed thread shutdown"));
            }
            return;
        }

        T result = null;
        Throwable failure = null;
        Throwable cleanupFailure = null;
        boolean outcomeClaimed = false;
        List<ThreadContextCleaner> cleaners = core.snapshotThreadContextCleaners();

        Throwable beforeFailure = core.clearThreadContexts(cleaners, "worker-before-task");
        if (beforeFailure != null) {
            handle.markFinished();
            publisher.finishHandle(handle);
            if (handle.claimOutcome(TaskOutcome.FAILURE)) {
                runtime.failedTaskCount.incrementAndGet();
                publisher.publishFailure(handle, beforeFailure);
            }
            ManagerCore.retireThreadAfterContextFailure(beforeFailure);
            return;
        }

        try {
            // worker-before-task 已清空 MDC；无调用方上下文时避免重复 clear。
            if (callerMdc != null && !callerMdc.isEmpty()) {
                ManagerUtils.applyMdc(callerMdc);
            }
            MDC.put("smartPool", handle.poolName);
            MDC.put("smartTask", handle.taskName);
            if (handle.businessTaskKey != null) {
                MDC.put("smartTaskKey", handle.businessTaskKey);
            }
            result = task.call();
            outcomeClaimed = handle.claimOutcome(TaskOutcome.SUCCESS);
        } catch (Throwable e) {
            failure = e;
            outcomeClaimed = handle.claimOutcome(TaskOutcome.FAILURE);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            handle.markFinished();
            publisher.finishHandle(handle);
            cleanupFailure = core.clearThreadContexts(cleaners, "worker-after-task");
        }

        if (failure == null) {
            if (outcomeClaimed) {
                publisher.publishValue(handle, result);
            }
        } else {
            if (outcomeClaimed) {
                runtime.failedTaskCount.incrementAndGet();
                publisher.publishFailure(handle, failure);
            }
        }

        if (failure instanceof Error) {
            throw (Error) failure;
        }
        if (cleanupFailure != null) {
            ManagerCore.retireThreadAfterContextFailure(cleanupFailure);
        }
    }

    void executeTimeoutTask(PoolRuntime runtime, TaskHandle<?> handle, long timeoutMillis) {
        ManagedExecution previous = core.enterManagedExecution(ManagedExecution.TIMEOUT);
        try {
            if (manager.observeManagedShutdown("timeout-task")) {
                return;
            }
            TimeoutException exception = new TimeoutException(
                    "task exceeded timeout " + timeoutMillis + "ms: " + handle.taskName);
            if (!handle.claimOutcome(TaskOutcome.TIMED_OUT)) {
                return;
            }
            runtime.timedOutTaskCount.incrementAndGet();
            interruptWorker(handle, true);
            publisher.publishFailure(handle, exception);
        } finally {
            core.restoreManagedExecution(previous);
        }
    }

    boolean cancelResultFuture(TaskHandle<?> handle, boolean mayInterruptIfRunning, boolean isolate) {
        if (handle.getResultFuture().isAbandoned()) {
            return true;
        }
        if (handle.getOutcome() != TaskOutcome.PENDING) {
            if (handle.getOutcome() != TaskOutcome.CANCELLED) {
                return false;
            }
            if (isolate) {
                return true;
            }
            return handle.getResultFuture().cancelDirect(mayInterruptIfRunning)
                    || handle.getResultFuture().isCancelled();
        }
        if (!handle.claimOutcome(TaskOutcome.CANCELLED)) {
            return handle.getOutcome() == TaskOutcome.CANCELLED
                    && (isolate || (handle.getResultFuture().cancelDirect(mayInterruptIfRunning)
                    || handle.getResultFuture().isCancelled()));
        }

        handle.cancelTimeout();
        if (handle.tryCancelQueued()) {
            removeWorkerQuietly(handle);
            publisher.finishHandle(handle);
        } else if (handle.getState() == TaskState.RUNNING) {
            interruptWorker(handle, mayInterruptIfRunning);
        }

        if (isolate) {
            publisher.publishCompletion(handle, new Runnable() {
                @Override
                public void run() {
                    handle.getResultFuture().cancelDirect(mayInterruptIfRunning);
                }
            }, false);
            return true;
        }
        return handle.getResultFuture().cancelDirect(mayInterruptIfRunning);
    }

    private void interruptWorker(TaskHandle<?> handle, boolean mayInterruptIfRunning) {
        if (!mayInterruptIfRunning) {
            return;
        }
        Thread worker = handle.getWorkerThread();
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void removeWorkerQuietly(TaskHandle<?> handle) {
        java.util.concurrent.Future<?> workerTask = handle.getWorkerTask();
        if (workerTask != null) {
            if (workerTask instanceof Runnable) {
                handle.runtime.executor.remove((Runnable) workerTask);
            }
            workerTask.cancel(false);
        }
    }
}
