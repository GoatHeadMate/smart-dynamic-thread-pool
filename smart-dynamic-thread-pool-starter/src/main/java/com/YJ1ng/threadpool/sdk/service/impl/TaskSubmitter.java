package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import com.YJ1ng.threadpool.sdk.common.ManagerUtils;

import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.SubmitStatus;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.domain.AdmissionMode;
import com.YJ1ng.threadpool.sdk.domain.TaskPriority;
import com.YJ1ng.threadpool.sdk.domain.TaskRecoveryHints;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 任务提交编排：防重、结果发布许可预留、超时注册与入池。 */
final class TaskSubmitter {

    private static final Logger LOGGER = LoggerFactory.getLogger(TaskSubmitter.class);

    private final DynamicThreadPoolManagerImpl manager;

    TaskSubmitter(DynamicThreadPoolManagerImpl manager) {
        this.manager = manager;
    }

    Submission<Void> submit(String poolName, String taskKey, final Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("task must not be null");
        }
        final String taskName = task.getClass().getSimpleName();
        final String businessKey = ManagerUtils.trimToNull(taskKey);
        return submitNormalized(poolName, taskName, businessKey, TaskOptions.defaults(), new Callable<Void>() {
            @Override
            public Void call() {
                task.run();
                return null;
            }
        });
    }

    <T> Submission<T> submit(String poolName, TaskOptions options, final Callable<T> task) {
        if (task == null) {
            throw new IllegalArgumentException("task must not be null");
        }
        if (options == null) {
            options = TaskOptions.defaults();
        }

        String taskName = ManagerUtils.trimToDefault(options.getTaskName(), "anonymous-task");
        String businessKey = ManagerUtils.trimToNull(options.getTaskKey());
        return submitNormalized(poolName, taskName, businessKey, options, task);
    }

    private <T> Submission<T> submitNormalized(String poolName,
                                               String taskName,
                                               String businessKey,
                                               TaskOptions options,
                                               final Callable<T> task) {
        if (manager.state.get() != ManagerState.RUNNING) {
            return Submission.rejected(SubmitStatus.SHUTDOWN,
                    poolName == null ? null : poolName.trim(), businessKey,
                    "thread pool manager is not accepting tasks");
        }
        String normalizedPoolName = ManagerUtils.normalizePoolName(poolName);
        TaskPriority priority = options.getPriority() == null ? TaskPriority.NORMAL : options.getPriority();

        PoolRuntime runtime = manager.pools.get(normalizedPoolName);
        if (runtime == null) {
            throw new IllegalArgumentException("smart thread pool does not exist: " + normalizedPoolName);
        }
        if (runtime.admissionMode == AdmissionMode.PAUSED
                || runtime.admissionMode == AdmissionMode.SHED_LOW_PRIORITY
                && priority == TaskPriority.LOW) {
            runtime.rejectedTaskCount.incrementAndGet();
            return Submission.rejected(SubmitStatus.BUSY, normalizedPoolName, businessKey,
                    "pool admission mode does not accept this task priority");
        }
        TaskIdentity internalKey = businessKey == null
                ? TaskIdentity.anonymous(normalizedPoolName, manager.core.nextAnonymousTaskId())
                : new TaskIdentity(normalizedPoolName, businessKey);
        if (businessKey != null && manager.core.runningTasks.containsKey(internalKey)) {
            return Submission.rejected(SubmitStatus.DUPLICATE, normalizedPoolName, businessKey,
                    "a task with the same key is already running");
        }
        if (runtime.recovery.isStranded()
                || isStranded(manager.core.timeoutRecovery)
                || isStranded(manager.core.completionRecovery)) {
            runtime.rejectedTaskCount.incrementAndGet();
            return Submission.rejected(SubmitStatus.BUSY, normalizedPoolName, businessKey,
                    "executor has queued work but no live worker");
        }
        if (!runtime.completionPermits.tryAcquire()) {
            runtime.rejectedTaskCount.incrementAndGet();
            return Submission.rejected(SubmitStatus.BUSY, normalizedPoolName, businessKey,
                    "pool result publication capacity is full");
        }

        long timeoutMillis = ManagerUtils.resolveTimeout(options, runtime.defaultTimeoutMillis);
        final Map<String, String> callerMdc = ManagerUtils.copyMdc();

        final TaskHandle<T> handle = new TaskHandle<T>(runtime, normalizedPoolName,
                taskName, businessKey, internalKey, recoveryHints(options, priority));
        TaskResultFuture<T> future = new TaskResultFuture<T>(new CancellationController() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning, boolean isolate) {
                return manager.taskEngine.cancelResultFuture(handle, mayInterruptIfRunning, isolate);
            }

            @Override
            public void finishCancellationPublication() {
                handle.releaseCompletionPermit();
            }
        });
        handle.setResultFuture(future);
        handle.setCompletionPermit(runtime.completionPermits);

        FutureTask<Void> workerTask = new ErrorPropagatingFutureTask(new Runnable() {
            @Override
            public void run() {
                manager.taskEngine.executeTask(runtime, handle, callerMdc, task);
            }
        });
        handle.setWorkerTask(workerTask);

        if (businessKey != null) {
            TaskHandle<?> existing = manager.core.runningTasks.putIfAbsent(internalKey, handle);
            if (existing != null) {
                handle.releaseCompletionPermit();
                return Submission.rejected(SubmitStatus.DUPLICATE, normalizedPoolName, businessKey,
                        "a task with the same key is already running");
            }
        } else {
            manager.core.runningTasks.put(internalKey, handle);
        }

        String submissionStage = "timeout-scheduler";
        try {
            if (timeoutMillis > 0L && !future.isDone()) {
                ScheduledThreadPoolExecutor scheduler = manager.timeoutScheduler;
                if (scheduler == null) {
                    throw new RejectedExecutionException("timeout scheduler is unavailable");
                }
                ScheduledFuture<?> timeoutFuture = scheduler.schedule(new Runnable() {
                    @Override
                    public void run() {
                        manager.taskEngine.executeTimeoutTask(runtime, handle, timeoutMillis);
                    }
                }, timeoutMillis, TimeUnit.MILLISECONDS);
                handle.setTimeoutFuture(timeoutFuture);
            }

            if (handle.getOutcome() != TaskOutcome.PENDING) {
                runtime.acceptedTaskCount.incrementAndGet();
                return Submission.accepted(normalizedPoolName, businessKey, future,
                        mayInterrupt -> manager.taskEngine.cancelResultFuture(handle, mayInterrupt, true));
            }

            submissionStage = "worker-executor";
            runtime.executor.execute(workerTask);
            // 取消可能发生在句柄发布后、execute 真正入队前；execute 返回后补做精确移除。
            if (workerTask.isCancelled()) {
                Throwable cleanupFatal = removeQueuedWorkerQuietly(handle, "post-enqueue-cancel");
                rethrowFatal(cleanupFatal);
            }
            runtime.acceptedTaskCount.incrementAndGet();
            return accepted(normalizedPoolName, businessKey, handle);
        } catch (RejectedExecutionException e) {
            WorkerExecuteFailureResolution resolution = resolveWorkerExecuteFailure(handle);
            if ("worker-executor".equals(submissionStage)
                    && !resolution.preventedBeforeStart) {
                runtime.acceptedTaskCount.incrementAndGet();
                rethrowFatal(resolution.fatalFailure);
                return accepted(normalizedPoolName, businessKey, handle);
            }

            TaskOutcome rejectedOutcome = manager.state.get() == ManagerState.RUNNING
                    ? TaskOutcome.REJECTED : TaskOutcome.SHUTDOWN;
            if (!handle.claimOutcome(rejectedOutcome)) {
                // 超时、取消或停机已先取得结果归属，不能把真实结果改写为拒绝。
                runtime.acceptedTaskCount.incrementAndGet();
                rethrowFatal(resolution.fatalFailure);
                return accepted(normalizedPoolName, businessKey, handle);
            }
            try {
                handle.getResultFuture().completeFailureDirect(e);
            } finally {
                handle.releaseCompletionPermit();
            }
            runtime.rejectedTaskCount.incrementAndGet();
            rethrowFatal(resolution.fatalFailure);
            SubmitStatus status = rejectedOutcome == TaskOutcome.SHUTDOWN
                    ? SubmitStatus.SHUTDOWN : SubmitStatus.BUSY;
            String message = status == SubmitStatus.SHUTDOWN
                    ? "thread pool manager is shutting down"
                    : "timeout-scheduler".equals(submissionStage)
                    ? "timeout scheduler is unavailable"
                    : "thread pool and queue are full";
            return Submission.rejected(status, normalizedPoolName, businessKey, message);
        } catch (RuntimeException e) {
            if ("worker-executor".equals(submissionStage)) {
                return settleUnexpectedWorkerExecuteFailure(runtime, handle,
                        normalizedPoolName, businessKey, e);
            }
            cleanupFailedSubmission(handle, e);
            throw e;
        } catch (Error e) {
            if ("worker-executor".equals(submissionStage)) {
                return settleUnexpectedWorkerExecuteFailure(runtime, handle,
                        normalizedPoolName, businessKey, e);
            }
            cleanupFailedSubmission(handle, e);
            throw e;
        }
    }

    private <T> Submission<T> accepted(String poolName, String businessKey,
                                        final TaskHandle<T> handle) {
        return Submission.accepted(poolName, businessKey, handle.getResultFuture(),
                mayInterrupt -> manager.taskEngine.cancelResultFuture(handle, mayInterrupt, true));
    }

    private static TaskRecoveryHints recoveryHints(TaskOptions options, TaskPriority priority) {
        if (options.getTaskType() == null
                && options.getDownstream() == null
                && priority == TaskPriority.NORMAL
                && !options.isIdempotent()
                && !options.isSafeToCancelWhileQueued()
                && !options.isSafeToInterruptWhenRunning()) {
            return TaskRecoveryHints.DEFAULT_OPTIONS;
        }
        return new TaskRecoveryHints(options.getTaskType(), options.getDownstream(), priority,
                options.isIdempotent(), options.isSafeToCancelWhileQueued(),
                options.isSafeToInterruptWhenRunning());
    }

    /**
     * execute 抛异常后，只有 QUEUED -> CANCELLED 成功才证明业务代码尚未开始。
     * JDK 17 的 ThreadPoolExecutor 仍可能先入队，再在补建工作线程失败时抛异常。
     */
    private WorkerExecuteFailureResolution resolveWorkerExecuteFailure(TaskHandle<?> handle) {
        if (!handle.tryCancelQueued()) {
            Future<?> workerTask = handle.getWorkerTask();
            Throwable fatalFailure = workerTask != null && workerTask.isCancelled()
                    ? removeQueuedWorkerQuietly(handle, "cancel-raced-with-execute-failure")
                    : null;
            return new WorkerExecuteFailureResolution(false, fatalFailure);
        }

        Throwable fatalFailure = cancelTimeoutQuietly(handle, "worker-execute-failure");
        Future<?> workerTask = handle.getWorkerTask();
        if (workerTask != null) {
            try {
                workerTask.cancel(false);
            } catch (Throwable failure) {
                fatalFailure = mergeFatal(fatalFailure, captureCleanupFailure(
                        handle, "cancel worker after execute failure", failure));
            }
        }
        fatalFailure = mergeFatal(fatalFailure,
                removeQueuedWorkerQuietly(handle, "worker-execute-failure"));
        try {
            manager.publisher.finishHandle(handle);
        } catch (Throwable failure) {
            fatalFailure = mergeFatal(fatalFailure, captureCleanupFailure(
                    handle, "finish handle after execute failure", failure));
        }
        return new WorkerExecuteFailureResolution(true, fatalFailure);
    }

    /** 已开始的任务保持 ACCEPTED；确认未开始的任务完成清理后原样抛出基础设施异常。 */
    private <T> Submission<T> settleUnexpectedWorkerExecuteFailure(
            PoolRuntime runtime, TaskHandle<T> handle, String poolName,
            String businessKey, Throwable failure) {
        WorkerExecuteFailureResolution resolution = resolveWorkerExecuteFailure(handle);
        if (!resolution.preventedBeforeStart
                || !handle.claimOutcome(TaskOutcome.FAILURE)) {
            runtime.acceptedTaskCount.incrementAndGet();
            try {
                LOGGER.error("worker executor threw after task admission; preserving ACCEPTED: "
                                + "pool={}, task={}, key={}",
                        poolName, handle.taskName, businessKey, failure);
            } catch (Throwable loggingFailure) {
                resolution.fatalFailure = mergeFatal(resolution.fatalFailure,
                        fatalOnly(loggingFailure));
            }
            if (isJvmFatal(failure)) {
                resolution.fatalFailure = mergeFatal(resolution.fatalFailure, failure);
            }
            rethrowFatal(resolution.fatalFailure);
            return accepted(poolName, businessKey, handle);
        }

        try {
            handle.getResultFuture().completeFailureDirect(failure);
        } finally {
            handle.releaseCompletionPermit();
        }
        if (resolution.fatalFailure != null && resolution.fatalFailure != failure) {
            failure.addSuppressed(resolution.fatalFailure);
        }
        rethrowFatal(resolution.fatalFailure);
        rethrowUnchecked(failure);
        throw new IllegalStateException("unreachable worker execute failure path");
    }

    private void cleanupFailedSubmission(TaskHandle<?> handle, Throwable failure) {
        WorkerExecuteFailureResolution resolution = resolveWorkerExecuteFailure(handle);
        if (handle.claimOutcome(TaskOutcome.FAILURE)) {
            try {
                handle.getResultFuture().completeFailureDirect(failure);
            } finally {
                handle.releaseCompletionPermit();
            }
        }
        if (resolution.fatalFailure != null && resolution.fatalFailure != failure) {
            failure.addSuppressed(resolution.fatalFailure);
        }
        rethrowFatal(resolution.fatalFailure);
    }

    private Throwable cancelTimeoutQuietly(TaskHandle<?> handle, String phase) {
        try {
            handle.cancelTimeout();
            return null;
        } catch (Throwable failure) {
            return captureCleanupFailure(handle, "cancel timeout: " + phase, failure);
        }
    }

    private Throwable removeQueuedWorkerQuietly(TaskHandle<?> handle, String phase) {
        Future<?> workerTask = handle.getWorkerTask();
        if (!(workerTask instanceof Runnable)) {
            return null;
        }
        try {
            handle.runtime.executor.remove((Runnable) workerTask);
            return null;
        } catch (Throwable failure) {
            return captureCleanupFailure(handle, "remove queued worker: " + phase, failure);
        }
    }

    private static Throwable captureCleanupFailure(TaskHandle<?> handle,
                                                   String action,
                                                   Throwable failure) {
        Throwable fatal = fatalOnly(failure);
        try {
            LOGGER.error("failed to {}: pool={}, task={}, key={}",
                    action, handle.poolName, handle.taskName,
                    handle.businessTaskKey, failure);
        } catch (Throwable loggingFailure) {
            fatal = mergeFatal(fatal, fatalOnly(loggingFailure));
        }
        return fatal;
    }

    private static Throwable mergeFatal(Throwable current, Throwable candidate) {
        if (candidate == null) {
            return current;
        }
        if (current == null) {
            return candidate;
        }
        if (current != candidate) {
            current.addSuppressed(candidate);
        }
        return current;
    }

    private static Throwable fatalOnly(Throwable failure) {
        return isJvmFatal(failure) ? failure : null;
    }

    private static boolean isJvmFatal(Throwable failure) {
        return failure instanceof ThreadDeath || failure instanceof VirtualMachineError;
    }

    private static void rethrowFatal(Throwable failure) {
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure != null) {
            throw new IllegalStateException("unexpected checked fatal failure", failure);
        }
    }

    private static void rethrowUnchecked(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new IllegalStateException("unexpected checked infrastructure failure", failure);
    }

    private static boolean isStranded(ExecutorRecovery recovery) {
        return recovery != null && recovery.isStranded();
    }

    private static final class WorkerExecuteFailureResolution {
        private final boolean preventedBeforeStart;
        private Throwable fatalFailure;

        private WorkerExecuteFailureResolution(boolean preventedBeforeStart,
                                               Throwable fatalFailure) {
            this.preventedBeforeStart = preventedBeforeStart;
            this.fatalFailure = fatalFailure;
        }
    }

    /** 保留原项目语义：业务代码抛出 Error 时淘汰当前工作线程，而非被 FutureTask 静默吸收。 */
    private static final class ErrorPropagatingFutureTask extends FutureTask<Void> {

        private volatile ErrorCapturingRunnable task;

        private ErrorPropagatingFutureTask(Runnable runnable) {
            this(new ErrorCapturingRunnable(runnable));
        }

        private ErrorPropagatingFutureTask(ErrorCapturingRunnable task) {
            super(task, null);
            this.task = task;
        }

        @Override
        public void run() {
            ErrorCapturingRunnable current = task;
            try {
                super.run();
                Error failure = current == null ? null : current.getAndClearFailure();
                if (failure != null) {
                    throw failure;
                }
            } finally {
                if (current != null) {
                    current.releaseDelegate();
                }
                task = null;
            }
        }

        @Override
        protected void done() {
            ErrorCapturingRunnable current = task;
            if (isCancelled() && current != null) {
                current.releaseDelegate();
            }
        }
    }

    private static final class ErrorCapturingRunnable implements Runnable {
        private final AtomicReference<Runnable> delegate;
        private volatile Error failure;

        private ErrorCapturingRunnable(Runnable delegate) {
            this.delegate = new AtomicReference<Runnable>(delegate);
        }

        @Override
        public void run() {
            Runnable current = delegate.getAndSet(null);
            if (current == null) {
                return;
            }
            try {
                current.run();
            } catch (Error error) {
                failure = error;
                throw error;
            }
        }

        private Error getAndClearFailure() {
            Error current = failure;
            failure = null;
            return current;
        }

        private void releaseDelegate() {
            delegate.set(null);
        }
    }
}
