package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.domain.AdmissionMode;
import com.YJ1ng.threadpool.sdk.domain.TaskPriority;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolRecoveryControl;
import com.YJ1ng.threadpool.sdk.service.RecoveryAction;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionRequest;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionResult;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.TaskState;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Starter 内部受控动作实现；策略、签名和外部授权由上层控制面负责。 */
final class HealingRecoverySupport implements DynamicThreadPoolRecoveryControl {

    private final DynamicThreadPoolManagerImpl manager;
    private final HealingQuerySupport query;

    HealingRecoverySupport(DynamicThreadPoolManagerImpl manager, HealingQuerySupport query) {
        this.manager = manager;
        this.query = query;
    }

    @Override
    public RecoveryActionResult executeRecoveryAction(RecoveryActionRequest request) {
        if (request == null || request.getAction() == null) {
            return result(request, RecoveryActionResult.ActionStatus.REJECTED,
                    "INVALID_REQUEST", "recovery action request is required", 0L, 0L, 0);
        }
        String commandId = ManagerUtils.trimToNull(request.getCommandId());
        if (commandId == null) {
            return result(request, RecoveryActionResult.ActionStatus.REJECTED,
                    "COMMAND_ID_REQUIRED", "commandId is required for idempotent recovery", 0L, 0L, 0);
        }
        return manager.core.recoveryCommandResults.computeIfAbsent(commandId,
                ignored -> executeOnceSafely(request));
    }

    private RecoveryActionResult executeOnceSafely(RecoveryActionRequest request) {
        try {
            return executeOnce(request);
        } catch (IllegalArgumentException failure) {
            return result(request, RecoveryActionResult.ActionStatus.REJECTED,
                    "INVALID_ACTION", failure.getMessage(), 0L, 0L, 0);
        } catch (RuntimeException failure) {
            return result(request, RecoveryActionResult.ActionStatus.FAILED,
                    "ACTION_FAILED", failure.toString(), 0L, 0L, 0);
        }
    }

    private RecoveryActionResult executeOnce(RecoveryActionRequest request) {
        RecoveryAction action = request.getAction();
        PoolRuntime runtime = request.getPoolName() == null
                ? null : query.requireRuntime(ManagerUtils.normalizePoolName(request.getPoolName()));
        long before = runtime == null ? 0L : runtime.configVersion.get();
        if (runtime != null && !manager.querySupport.matchesConfigVersion(
                runtime, request.getExpectedConfigVersion())) {
            return result(request, RecoveryActionResult.ActionStatus.STALE,
                    "CONFIG_VERSION_MISMATCH", "pool configuration changed after the plan was created",
                    before, before, 0);
        }

        return switch (action) {
            case TRIGGER_WORKER_RECOVERY -> executeWorkerRecovery(request, runtime, before);
            case CANCEL_OVERDUE_QUEUED_TASKS -> cancelOverdue(request, runtime, before);
            case INTERRUPT_SAFE_RUNNING_TASK -> interruptSafeRunning(request, runtime, before);
            case SET_ADMISSION_NORMAL -> setAdmission(request, runtime, AdmissionMode.NORMAL, before);
            case SET_ADMISSION_SHED_LOW_PRIORITY ->
                    setAdmission(request, runtime, AdmissionMode.SHED_LOW_PRIORITY, before);
            case SET_ADMISSION_PAUSED -> setAdmission(request, runtime, AdmissionMode.PAUSED, before);
            case TEMPORARY_RESIZE -> temporaryResize(request, runtime, before);
            case RESTORE_BASELINE_CONFIG -> restoreBaseline(request, runtime, before);
        };
    }

    private RecoveryActionResult executeWorkerRecovery(RecoveryActionRequest request,
                                                       PoolRuntime runtime, long before) {
        requirePool(runtime);
        long attemptsBefore = runtime.recovery.getAttemptCount();
        runtime.recovery.attemptRecovery();
        boolean recovered = !runtime.recovery.requiresCoreRecovery();
        return result(request, recovered ? RecoveryActionResult.ActionStatus.APPLIED
                        : RecoveryActionResult.ActionStatus.FAILED,
                recovered ? "WORKER_RECOVERED" : "WORKER_RECOVERY_PENDING",
                recovered ? "worker recovery completed" : "worker recovery did not restore core capacity",
                before, runtime.configVersion.get(),
                runtime.recovery.getAttemptCount() > attemptsBefore ? 1 : 0);
    }

    private RecoveryActionResult cancelOverdue(RecoveryActionRequest request,
                                               PoolRuntime runtime, long before) {
        requirePool(runtime);
        long threshold = request.getOverdueMillis();
        if (threshold <= 0L) {
            throw new IllegalArgumentException("overdueMillis must be greater than zero");
        }
        int affected = 0;
        long now = System.nanoTime();
        for (TaskHandle<?> handle : manager.core.runningTasks.values()) {
            if (handle.runtime != runtime || handle.getState() != TaskState.QUEUED
                    || !handle.recoveryHints.safeToCancelWhileQueued()
                    || handle.queuedMillis(now) < threshold) {
                continue;
            }
            if (manager.taskEngine.cancelResultFuture(handle, false, true)) {
                affected++;
            }
        }
        return result(request, affected == 0 ? RecoveryActionResult.ActionStatus.NOOP
                        : RecoveryActionResult.ActionStatus.APPLIED,
                affected == 0 ? "NO_OVERDUE_TASK" : "QUEUED_TASKS_CANCELLED",
                "cancelled overdue queued tasks: " + affected,
                before, runtime.configVersion.get(), affected);
    }

    private RecoveryActionResult interruptSafeRunning(RecoveryActionRequest request,
                                                      PoolRuntime runtime, long before) {
        requirePool(runtime);
        String taskKeyHash = ManagerUtils.trimToNull(request.getTaskKeyHash());
        String taskKey = ManagerUtils.trimToNull(request.getTaskKey());
        if (taskKeyHash == null && taskKey == null) {
            throw new IllegalArgumentException("taskKeyHash is required");
        }
        for (TaskHandle<?> handle : manager.core.runningTasks.values()) {
            boolean keyMatches = taskKeyHash != null
                    ? taskKeyHash.equals(HealingQuerySupport.hashTaskKey(handle.businessTaskKey))
                    : taskKey.equals(handle.businessTaskKey);
            if (handle.runtime == runtime && keyMatches
                    && handle.getState() == TaskState.RUNNING
                    && handle.recoveryHints.safeToInterruptWhenRunning()) {
                boolean accepted = manager.taskEngine.cancelResultFuture(handle, true, true);
                return result(request, accepted ? RecoveryActionResult.ActionStatus.APPLIED
                                : RecoveryActionResult.ActionStatus.NOOP,
                        accepted ? "INTERRUPT_REQUESTED" : "TASK_NOT_CANCELLABLE",
                        "interrupt requested for explicitly safe task", before,
                        runtime.configVersion.get(), accepted ? 1 : 0);
            }
        }
        return result(request, RecoveryActionResult.ActionStatus.NOOP,
                "SAFE_RUNNING_TASK_NOT_FOUND", "no matching safe running task", before,
                runtime.configVersion.get(), 0);
    }

    private RecoveryActionResult setAdmission(RecoveryActionRequest request,
                                              PoolRuntime runtime, AdmissionMode mode, long before) {
        requirePool(runtime);
        long ttlMillis = request.getTtlMillis() <= 0L ? 60_000L : request.getTtlMillis();
        if (mode != AdmissionMode.NORMAL
                && (ttlMillis <= 0L || ttlMillis > 3_600_000L)) {
            throw new IllegalArgumentException("non-normal admission mode requires ttlMillis in (0, 3600000]");
        }
        if (mode != AdmissionMode.NORMAL) {
            ScheduledExecutorService scheduler = recoveryScheduler();
            if (scheduler == null || scheduler.isShutdown()) {
                throw new IllegalStateException("recovery scheduler is unavailable for temporary admission mode");
            }
        }
        manager.querySupport.setAdmissionMode(runtime, mode);
        if (mode != AdmissionMode.NORMAL) {
            ScheduledExecutorService scheduler = recoveryScheduler();
            long expectedVersion = runtime.configVersion.get();
            scheduler.schedule(() -> {
                if (runtime.configVersion.get() == expectedVersion
                    && runtime.admissionMode == mode) {
                    manager.querySupport.setAdmissionMode(runtime, AdmissionMode.NORMAL);
                }
            }, ttlMillis, TimeUnit.MILLISECONDS);
        }
        return result(request, RecoveryActionResult.ActionStatus.APPLIED,
                "ADMISSION_UPDATED", "admission mode changed to " + mode + " with TTL " + ttlMillis + "ms",
                before, runtime.configVersion.get(), 1);
    }

    private ScheduledExecutorService recoveryScheduler() {
        ScheduledExecutorService scheduler = manager.recoveryScheduler;
        if (scheduler != null && !scheduler.isShutdown()) {
            return scheduler;
        }
        return manager.timeoutScheduler;
    }

    private RecoveryActionResult temporaryResize(RecoveryActionRequest request,
                                                 PoolRuntime runtime, long before) {
        requirePool(runtime);
        if (request.getTtlMillis() <= 0L || request.getTtlMillis() > 3_600_000L) {
            throw new IllegalArgumentException("ttlMillis must be in (0, 3600000]");
        }
        if (request.getCoreSize() <= 0 || request.getMaxSize() < request.getCoreSize()) {
            throw new IllegalArgumentException("temporary resize requires valid core/max values");
        }
        ScheduledExecutorService scheduler = recoveryScheduler();
        if (scheduler == null || scheduler.isShutdown()) {
            throw new IllegalStateException("recovery scheduler is unavailable for temporary resize");
        }
        manager.querySupport.updatePoolConfig(runtime.poolName, request.getCoreSize(),
                request.getMaxSize(), request.getQueueCapacity(), null);
        long expiresAt = System.currentTimeMillis() + request.getTtlMillis();
        manager.querySupport.markTemporaryResize(runtime, expiresAt);
        long expectedVersion = runtime.configVersion.get();
        scheduler.schedule(() -> {
            if (runtime.temporaryResizeExpiresAtMillis <= System.currentTimeMillis()
                    && runtime.configVersion.get() == expectedVersion) {
                manager.querySupport.restoreBaseline(runtime);
            }
        }, request.getTtlMillis(), TimeUnit.MILLISECONDS);
        return result(request, RecoveryActionResult.ActionStatus.APPLIED,
                "TEMPORARY_RESIZE_APPLIED", "temporary resize applied with TTL",
                before, runtime.configVersion.get(), 1);
    }

    private RecoveryActionResult restoreBaseline(RecoveryActionRequest request,
                                                PoolRuntime runtime, long before) {
        requirePool(runtime);
        manager.querySupport.restoreBaseline(runtime);
        return result(request, RecoveryActionResult.ActionStatus.APPLIED,
                "BASELINE_RESTORED", "baseline configuration restored",
                before, runtime.configVersion.get(), 1);
    }

    private static void requirePool(PoolRuntime runtime) {
        if (runtime == null) {
            throw new IllegalArgumentException("poolName is required for this action");
        }
    }

    private static RecoveryActionResult result(RecoveryActionRequest request,
                                               RecoveryActionResult.ActionStatus status,
                                               String reasonCode,
                                               String message,
                                               long before,
                                               long after,
                                               int affected) {
        return new RecoveryActionResult(request == null ? null : request.getCommandId(),
                request == null ? null : request.getAction(), status, reasonCode, message,
                before, after, affected, Instant.now());
    }
}
