package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.ManagedExecution;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.service.impl.context.TaskExecutionContexts;

import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;

/** 任务结果的受控发布：由完成执行器隔离执行用户回调，并在完成后归还结果发布许可。 */
final class ResultPublisher {

    private final DynamicThreadPoolManagerImpl manager;
    private final ManagerCore core;

    ResultPublisher(DynamicThreadPoolManagerImpl manager, ManagerCore core) {
        this.manager = manager;
        this.core = core;
    }

    <T> void publishValue(TaskHandle<T> handle, final T value) {
        publishCompletion(handle, new Runnable() {
            @Override
            public void run() {
                handle.getResultFuture().completeValueDirect(value);
            }
        }, true);
    }

    <T> void publishFailure(TaskHandle<T> handle, final Throwable failure) {
        publishCompletion(handle, new Runnable() {
            @Override
            public void run() {
                handle.getResultFuture().completeFailureDirect(failure);
            }
        }, true);
    }

    void publishCompletion(TaskHandle<?> handle, Runnable delegate, boolean releasePermitAfterRun) {
        CompletionRunnable completion = new CompletionRunnable(handle, delegate, releasePermitAfterRun);
        ThreadPoolExecutor executor = core.completionExecutor;
        if (executor != null && !executor.isShutdown()) {
            try {
                executor.execute(completion);
                return;
            } catch (RejectedExecutionException rejected) {
                core.completionHandoffRetryCount.incrementAndGet();
                executor.remove(completion);
                if (manager.state.get() != com.YJ1ng.threadpool.sdk.service.enums.ManagerState.RUNNING) {
                    abandonCompletion(completion, "completion executor rejected after shutdown began");
                    return;
                }
            } catch (RuntimeException rejected) {
                core.completionHandoffRetryCount.incrementAndGet();
                executor.remove(completion);
                if (manager.state.get() != com.YJ1ng.threadpool.sdk.service.enums.ManagerState.RUNNING) {
                    abandonCompletion(completion, "completion executor failed after shutdown began");
                    return;
                }
            }
        } else if (manager.state.get() != com.YJ1ng.threadpool.sdk.service.enums.ManagerState.RUNNING) {
            abandonCompletion(completion, "completion executor unavailable after shutdown began");
            return;
        }
        core.completionFallbackCount.incrementAndGet();
        if (core.managedExecution.get() == null) {
            completion.runPreservingCallerContext();
        } else {
            completion.run();
        }
    }

    void finishHandle(TaskHandle<?> handle) {
        if (!handle.markCleanupDone()) {
            return;
        }
        handle.cancelChildren(true);
        handle.unregisterFromParent();
        handle.cancelTimeout();
        core.runningTasks.remove(handle.internalTaskKey, handle);
    }

    void cancelTrackedTasks() {
        CancellationException shutdownException = new CancellationException("application is shutting down");
        for (TaskHandle<?> handle : core.runningTasks.values()) {
            if (handle.claimOutcome(TaskOutcome.SHUTDOWN)) {
                handle.cancelTimeout();
                java.util.concurrent.Future<?> workerTask = handle.getWorkerTask();
                if (workerTask != null) {
                    workerTask.cancel(true);
                }
                publishFailure(handle, shutdownException);
            }
        }
        core.runningTasks.clear();
    }

    void abandonDroppedCompletions(List<Runnable> droppedTasks) {
        if (droppedTasks == null) {
            return;
        }
        for (Runnable droppedTask : droppedTasks) {
            if (droppedTask instanceof ResultPublisher.CompletionRunnable) {
                abandonCompletion((CompletionRunnable) droppedTask,
                        "completion executor forced shutdown");
            }
        }
    }

    private void abandonCompletion(CompletionRunnable completion, String reason) {
        if (!completion.abandon(reason)) {
            return;
        }
        core.completionAbandonedCount.incrementAndGet();
    }

    /** 任务结果发布包装器：在完成线程中清理上下文、执行发布动作并归还发布许可。 */
    private final class CompletionRunnable implements Runnable {
        private final TaskHandle<?> handle;
        private final Runnable delegate;
        private final boolean releasePermitAfterRun;
        private final AtomicBoolean executionClaimed = new AtomicBoolean(false);

        private CompletionRunnable(TaskHandle<?> handle, Runnable delegate, boolean releasePermitAfterRun) {
            this.handle = handle;
            this.delegate = delegate;
            this.releasePermitAfterRun = releasePermitAfterRun;
        }

        @Override
        public void run() {
            if (!executionClaimed.compareAndSet(false, true)) {
                return;
            }
            runClaimed(false, null);
        }

        /** 完成执行器异常时由调用线程兜底发布：保存并恢复 MDC，不调用无法恢复的清空式清理器。 */
        private void runPreservingCallerContext() {
            if (!executionClaimed.compareAndSet(false, true)) {
                return;
            }
            Map<String, String> callerMdc = ManagerUtils.copyMdc();
            runClaimed(true, callerMdc);
        }

        private void runClaimed(boolean preserveCallerContext, Map<String, String> callerMdc) {
            ManagedExecution previous = core.enterManagedExecution(ManagedExecution.COMPLETION);
            boolean waitProtection =
                    manager.relationshipPolicy.isBlockingWaitProtectionEnabled();
            Boolean previousCompletion = waitProtection
                    ? TaskExecutionContexts.enterCompletion() : null;
            try {
                if (preserveCallerContext) {
                    try {
                        delegate.run();
                    } finally {
                        ManagerUtils.applyMdc(callerMdc);
                        releasePermitAfterRun();
                    }
                } else {
                    runCompletion();
                }
            } finally {
                if (waitProtection) {
                    TaskExecutionContexts.restoreCompletion(previousCompletion);
                }
                core.restoreManagedExecution(previous);
            }
        }

        private void runCompletion() {
            List<ThreadContextCleaner> cleaners = core.snapshotThreadContextCleaners();
            Throwable before = core.clearThreadContexts(cleaners, "completion-before");
            if (before != null) {
                core.clearThreadContexts(cleaners, "completion-after-preparation-failure");
                if (handle.getResultFuture().tryCompleteAbandoned(
                        "completion context preparation failed", before)) {
                    core.completionAbandonedCount.incrementAndGet();
                }
                if (releasePermitAfterRun) {
                    releasePermitAfterRun();
                } else {
                    handle.releaseCompletionPermit();
                }
                ManagerCore.retireThreadAfterContextFailure(before);
                return;
            }
            Throwable executionFailure = null;
            Throwable cleanupFailure = null;
            try {
                delegate.run();
            } catch (Throwable e) {
                executionFailure = e;
            } finally {
                cleanupFailure = core.clearThreadContexts(cleaners, "completion-after");
                releasePermitAfterRun();
            }
            if (executionFailure instanceof RuntimeException) {
                throw (RuntimeException) executionFailure;
            }
            if (executionFailure instanceof Error) {
                throw (Error) executionFailure;
            }
            if (executionFailure != null) {
                throw new IllegalStateException("smart completion delegate threw checked exception",
                        executionFailure);
            }
            if (cleanupFailure != null) {
                ManagerCore.retireThreadAfterContextFailure(cleanupFailure);
            }
        }

        private void releasePermitAfterRun() {
            if (releasePermitAfterRun) {
                handle.releaseCompletionPermit();
            }
        }

        private boolean abandon(String reason) {
            if (!executionClaimed.compareAndSet(false, true)) {
                return false;
            }
            boolean abandoned = handle.getResultFuture().tryCompleteAbandoned(reason, null);
            if (abandoned) {
                handle.releaseCompletionPermit();
            }
            return abandoned;
        }
    }
}
