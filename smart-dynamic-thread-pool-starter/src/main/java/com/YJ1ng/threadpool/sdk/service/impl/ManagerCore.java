package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.enums.ManagedExecution;

import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionResult;

/** 任务执行与结果发布共享的可变状态，以及线程上下文管理。 */
final class ManagerCore {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManagerCore.class);

    final ConcurrentMap<TaskIdentity, TaskHandle<?>> runningTasks =
            new ConcurrentHashMap<TaskIdentity, TaskHandle<?>>();
    final CopyOnWriteArrayList<ThreadContextCleaner> cleaners =
            new CopyOnWriteArrayList<ThreadContextCleaner>();
    final ThreadLocal<ManagedExecution> managedExecution = new ThreadLocal<ManagedExecution>();
    final AtomicLong completionHandoffRetryCount = new AtomicLong();
    final AtomicLong completionFallbackCount = new AtomicLong();
    final AtomicLong completionAbandonedCount = new AtomicLong();
    final AtomicLong anonymousTaskSequence = new AtomicLong();
    final ConcurrentMap<String, RecoveryActionResult> recoveryCommandResults =
            new ConcurrentHashMap<String, RecoveryActionResult>();
    volatile ThreadPoolExecutor completionExecutor;
    volatile ExecutorRecovery timeoutRecovery;
    volatile ExecutorRecovery completionRecovery;

    ManagedExecution enterManagedExecution(ManagedExecution execution) {
        ManagedExecution previous = managedExecution.get();
        managedExecution.set(execution);
        return previous;
    }

    void restoreManagedExecution(ManagedExecution previous) {
        if (previous == null) {
            managedExecution.remove();
        } else {
            managedExecution.set(previous);
        }
    }

    List<ThreadContextCleaner> snapshotThreadContextCleaners() {
        if (cleaners.isEmpty()) {
            return Collections.emptyList();
        }
        return new ArrayList<ThreadContextCleaner>(cleaners);
    }

    long nextAnonymousTaskId() {
        return anonymousTaskSequence.incrementAndGet();
    }

    Throwable clearThreadContexts(List<ThreadContextCleaner> snapshot, String phase) {
        Throwable failure = null;
        for (ThreadContextCleaner cleaner : snapshot) {
            try {
                cleaner.clear();
            } catch (Throwable t) {
                if (failure == null) {
                    failure = t;
                } else {
                    failure.addSuppressed(t);
                }
                LOGGER.error("failed to clear smart thread context: phase={}, cleaner={}",
                        phase, cleaner.getClass().getName(), t);
            }
        }
        try {
            MDC.clear();
        } catch (Throwable t) {
            if (failure == null) {
                failure = t;
            } else {
                failure.addSuppressed(t);
            }
        }
        return failure;
    }

    static void retireThreadAfterContextFailure(Throwable failure) {
        if (failure instanceof ThreadDeath) {
            throw (ThreadDeath) failure;
        }
        if (failure instanceof VirtualMachineError) {
            throw (VirtualMachineError) failure;
        }
        throw new ThreadContextCleanupError(
                "smart executor thread retired after context cleanup failure", failure);
    }

    /** 已完成任务结果收敛后用于淘汰上下文不可信线程的内部控制错误。 */
    static final class ThreadContextCleanupError extends Error {
        private static final long serialVersionUID = 1L;

        private ThreadContextCleanupError(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
