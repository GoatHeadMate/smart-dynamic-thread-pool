package com.YJ1ng.threadpool.sdk.service.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单个执行器的核心线程缺失检测、退避补建和降级状态。
 *
 * <p>防御执行器「仍运行、队列非空、核心线程不足（甚至为零）」的退化状态：当工作线程异常退出且补建失败后，
 * 队列任务会失去执行机会。周期巡检发现该状态后调用 {@code prestartAllCoreThreads()} 补回核心线程；
 * 连续失败达到阈值进入降级态，避免继续积压。</p>
 */
final class ExecutorRecovery {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExecutorRecovery.class);

    private static final int DEGRADED_FAILURES = 3;
    private static final long HEALTH_CHECK_INTERVAL_MILLIS = 1000L;
    private static final long MAX_BACKOFF_MILLIS = 30000L;

    enum State {
        HEALTHY,
        RECOVERING,
        DEGRADED
    }

    private final String name;
    private final AtomicLong attemptCount = new AtomicLong();
    private final AtomicLong successCount = new AtomicLong();
    private final AtomicLong failureCount = new AtomicLong();
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile State state = State.HEALTHY;
    private volatile long nextAttemptNanos;
    private volatile ThreadPoolExecutor executor;

    ExecutorRecovery(String name) {
        this.name = name;
    }

    void attach(ThreadPoolExecutor executor) {
        if (this.executor != null) {
            throw new IllegalStateException("executor recovery was attached more than once: " + name);
        }
        this.executor = executor;
    }

    /** 判断已接收任务是否因没有任何工作线程而失去执行机会。 */
    boolean isStranded() {
        ThreadPoolExecutor current = executor;
        return current != null
                && !current.isShutdown()
                && current.getPoolSize() == 0
                && !current.getQueue().isEmpty();
    }

    /** 判断非空队列是否仍缺少核心线程，需要巡检继续补建。 */
    boolean requiresCoreRecovery() {
        ThreadPoolExecutor current = executor;
        return current != null
                && !current.isShutdown()
                && current.getPoolSize() < current.getCorePoolSize()
                && !current.getQueue().isEmpty();
    }

    /** 执行一轮恢复巡检；到退避时间才真正尝试补建。 */
    void attemptRecovery() {
        if (!requiresCoreRecovery()) {
            markHealthyIfRecovered();
            return;
        }
        long now = System.nanoTime();
        if (nextAttemptNanos - now > 0L) {
            return;
        }

        state = State.RECOVERING;
        attemptCount.incrementAndGet();
        boolean creationFailed = false;
        try {
            executor.prestartAllCoreThreads();
        } catch (Throwable failure) {
            creationFailed = true;
            LOGGER.warn("smart executor recovery attempt threw: executor={}, reason={}",
                    name, failure.toString());
        }

        if (!requiresCoreRecovery()) {
            int previous = consecutiveFailures.getAndSet(0);
            nextAttemptNanos = 0L;
            state = State.HEALTHY;
            successCount.incrementAndGet();
            LOGGER.info("smart executor recovered: executor={}, previousConsecutiveFailures={}", name, previous);
            return;
        }

        int failures = consecutiveFailures.incrementAndGet();
        failureCount.incrementAndGet();
        if (failures >= DEGRADED_FAILURES) {
            state = State.DEGRADED;
        }
        nextAttemptNanos = now + TimeUnitSupport.millisToNanos(backoffMillis(failures));
        if (creationFailed && failures == 1) {
            LOGGER.warn("smart executor recovery failed: executor={}, consecutiveFailures={}, state={}",
                    name, failures, state);
        }
    }

    private void markHealthyIfRecovered() {
        if (state == State.HEALTHY) {
            return;
        }
        ThreadPoolExecutor current = executor;
        if (current == null || current.isShutdown() || requiresCoreRecovery()) {
            return;
        }
        int previous = consecutiveFailures.getAndSet(0);
        nextAttemptNanos = 0L;
        state = State.HEALTHY;
        LOGGER.info("smart executor returned to healthy state: executor={}, previousConsecutiveFailures={}",
                name, previous);
    }

    private static long backoffMillis(int failures) {
        int shift = Math.min(Math.max(0, failures - 1), 5);
        long delay = HEALTH_CHECK_INTERVAL_MILLIS << shift;
        return Math.min(delay, MAX_BACKOFF_MILLIS);
    }

    String stateName() {
        return state.name();
    }

    int getConsecutiveFailures() {
        return consecutiveFailures.get();
    }

    long getAttemptCount() {
        return attemptCount.get();
    }

    long getSuccessCount() {
        return successCount.get();
    }

    long getFailureCount() {
        return failureCount.get();
    }

    /** 避免直接依赖 TimeUnit 的辅助内部类，保持代码自包含。 */
    private static final class TimeUnitSupport {
        private TimeUnitSupport() {
        }

        private static long millisToNanos(long millis) {
            return millis * 1_000_000L;
        }
    }
}
