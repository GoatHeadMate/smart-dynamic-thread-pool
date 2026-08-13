package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.ManagerUtils;
import com.YJ1ng.threadpool.sdk.domain.AdmissionMode;
import com.YJ1ng.threadpool.sdk.domain.DeadlockSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolHealingSnapshot;
import com.YJ1ng.threadpool.sdk.domain.RunningTaskSnapshot;
import com.YJ1ng.threadpool.sdk.domain.TaskPriority;
import com.YJ1ng.threadpool.sdk.domain.TaskRecoveryHints;
import com.YJ1ng.threadpool.sdk.domain.ThreadStackSnapshot;
import com.YJ1ng.threadpool.sdk.service.enums.TaskOutcome;
import com.YJ1ng.threadpool.sdk.service.enums.TaskState;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 线程池自愈所需的只读数据转换，避免把内部任务句柄泄露到外部。 */
final class HealingQuerySupport {

    private final DynamicThreadPoolManagerImpl manager;

    HealingQuerySupport(DynamicThreadPoolManagerImpl manager) {
        this.manager = manager;
    }

    List<PoolHealingSnapshot> getPoolSnapshots() {
        List<PoolHealingSnapshot> result = new ArrayList<>();
        for (String name : manager.getPoolNames()) {
            result.add(getPoolSnapshot(name));
        }
        return result;
    }

    PoolHealingSnapshot getPoolSnapshot(String poolName) {
        String normalized = ManagerUtils.normalizePoolName(poolName);
        PoolRuntime runtime = requireRuntime(normalized);
        return new PoolHealingSnapshot(PoolFactory.buildSnapshot(runtime),
                runtime.configVersion.get(), runtime.admissionMode);
    }

    List<RunningTaskSnapshot> getRunningTasks(String poolName, int limit) {
        String normalized = ManagerUtils.normalizePoolName(poolName);
        requireRuntime(normalized);
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 100 : limit, 1000));
        long now = System.nanoTime();
        List<TaskHandle<?>> handles = new ArrayList<>();
        for (TaskHandle<?> handle : manager.core.runningTasks.values()) {
            if (normalized.equals(handle.poolName)) {
                handles.add(handle);
            }
        }
        handles.sort(Comparator.comparingLong(TaskHandle::getLastStateChangeNanos));
        List<RunningTaskSnapshot> result = new ArrayList<>(Math.min(safeLimit, handles.size()));
        for (TaskHandle<?> handle : handles) {
            if (result.size() >= safeLimit) {
                break;
            }
            Thread worker = handle.getWorkerThread();
            result.add(new RunningTaskSnapshot(
                    handle.poolName,
                    hashTaskKey(handle.businessTaskKey),
                    handle.taskName,
                    handle.recoveryHints.taskType(),
                    handle.recoveryHints.downstream(),
                    handle.recoveryHints.priority(),
                    handle.getState().name(),
                    handle.getOutcome().name(),
                    handle.queuedMillis(now),
                    handle.runningMillis(now),
                    worker == null ? -1L : worker.getId(),
                    worker == null ? null : worker.getName(),
                    worker == null ? null : stackSignature(worker),
                    handle.recoveryHints));
        }
        return result;
    }

    List<ThreadStackSnapshot> getThreadStacks(String poolName, int maxDepth) {
        String normalized = ManagerUtils.normalizePoolName(poolName);
        PoolRuntime runtime = requireRuntime(normalized);
        int safeDepth = Math.max(1, Math.min(maxDepth <= 0 ? 64 : maxDepth, 256));
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        Set<Long> ids = new HashSet<>();
        for (TaskHandle<?> handle : manager.core.runningTasks.values()) {
            if (normalized.equals(handle.poolName) && handle.getWorkerThread() != null) {
                ids.add(handle.getWorkerThread().getId());
            }
        }
        if (runtime.threadNamePrefix != null) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (thread.getName().startsWith(runtime.threadNamePrefix)) {
                    ids.add(thread.getId());
                }
            }
        }
        if (ids.isEmpty()) {
            return Collections.emptyList();
        }
        long[] threadIds = new long[ids.size()];
        int index = 0;
        for (Long id : ids) {
            threadIds[index++] = id;
        }
        ThreadInfo[] infos = bean.getThreadInfo(threadIds, safeDepth);
        List<ThreadStackSnapshot> result = new ArrayList<>();
        for (ThreadInfo info : infos) {
            if (info == null) {
                continue;
            }
            List<String> frames = new ArrayList<>();
            for (StackTraceElement frame : info.getStackTrace()) {
                frames.add(frame.toString());
            }
            long cpu = bean.isThreadCpuTimeSupported() && bean.isThreadCpuTimeEnabled()
                    ? bean.getThreadCpuTime(info.getThreadId()) : -1L;
            result.add(new ThreadStackSnapshot(info.getThreadId(), info.getThreadName(),
                    info.getThreadState().name(), cpu, info.getBlockedCount(), info.getWaitedCount(),
                    hashStack(frames), frames));
        }
        result.sort(Comparator.comparing(ThreadStackSnapshot::threadName));
        return result;
    }

    DeadlockSnapshot detectDeadlock() {
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long[] ids = bean.findDeadlockedThreads();
        if (ids == null || ids.length == 0) {
            return DeadlockSnapshot.none();
        }
        List<Long> threadIds = new ArrayList<>(ids.length);
        StringBuilder summary = new StringBuilder("deadlocked thread ids: ");
        for (int i = 0; i < ids.length; i++) {
            threadIds.add(ids[i]);
            if (i > 0) {
                summary.append(',');
            }
            summary.append(ids[i]);
        }
        return new DeadlockSnapshot(true, threadIds, summary.toString());
    }

    PoolRuntime requireRuntime(String poolName) {
        PoolRuntime runtime = manager.pools.get(poolName);
        if (runtime == null) {
            throw new IllegalArgumentException("smart thread pool does not exist: " + poolName);
        }
        return runtime;
    }

    static String hashTaskKey(String taskKey) {
        return taskKey == null ? null : sha256(taskKey);
    }

    private static String stackSignature(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        List<String> frames = new ArrayList<>();
        for (int i = 0; i < Math.min(stack.length, 8); i++) {
            frames.add(stack[i].toString());
        }
        return hashStack(frames);
    }

    private static String hashStack(List<String> frames) {
        if (frames == null || frames.isEmpty()) {
            return null;
        }
        return sha256(String.join("\n", frames));
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte valueByte : bytes) {
                result.append(String.format("%02x", valueByte));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the JDK", impossible);
        }
    }
}
