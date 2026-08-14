package com.YJ1ng.threadpool.sdk.domain;

/**
 * 全局结果发布执行器的只读运行快照。
 *
 * <p>该执行器只发布根 Future 终态并执行当时已注册的非异步依赖动作，不执行业务 I/O。
 * 该快照用于区分业务线程池饱和与结果发布容量耗尽。</p>
 */
public final class CompletionSnapshot {

    private final int poolSize;
    private final int maximumPoolSize;
    private final int activeCount;
    private final int queueSize;
    private final int queueRemainingCapacity;
    private final int availablePermits;
    private final long handoffRetryCount;
    private final long fallbackCount;
    private final long abandonedCount;
    private final String recoveryState;
    private final long recoveryAttemptCount;
    private final long recoverySuccessCount;
    private final long recoveryFailureCount;
    private final int recoveryConsecutiveFailures;
    private final String recoveryMonitorState;

    public CompletionSnapshot(int poolSize,
                              int maximumPoolSize,
                              int activeCount,
                              int queueSize,
                              int queueRemainingCapacity,
                              int availablePermits,
                              long fallbackCount) {
        this(poolSize, maximumPoolSize, activeCount, queueSize, queueRemainingCapacity,
                availablePermits, 0L, fallbackCount, 0L);
    }

    public CompletionSnapshot(int poolSize,
                              int maximumPoolSize,
                              int activeCount,
                              int queueSize,
                              int queueRemainingCapacity,
                              int availablePermits,
                              long handoffRetryCount,
                              long fallbackCount,
                              long abandonedCount) {
        this(poolSize, maximumPoolSize, activeCount, queueSize, queueRemainingCapacity,
                availablePermits, handoffRetryCount, fallbackCount, abandonedCount,
                "UNAVAILABLE", 0L, 0L, 0L, 0, "UNAVAILABLE");
    }

    public CompletionSnapshot(int poolSize,
                              int maximumPoolSize,
                              int activeCount,
                              int queueSize,
                              int queueRemainingCapacity,
                              int availablePermits,
                              long handoffRetryCount,
                              long fallbackCount,
                              long abandonedCount,
                              String recoveryState,
                              long recoveryAttemptCount,
                              long recoverySuccessCount,
                              long recoveryFailureCount,
                              int recoveryConsecutiveFailures) {
        this(poolSize, maximumPoolSize, activeCount, queueSize, queueRemainingCapacity,
                availablePermits, handoffRetryCount, fallbackCount, abandonedCount,
                recoveryState, recoveryAttemptCount, recoverySuccessCount,
                recoveryFailureCount, recoveryConsecutiveFailures, "UNAVAILABLE");
    }

    public CompletionSnapshot(int poolSize,
                              int maximumPoolSize,
                              int activeCount,
                              int queueSize,
                              int queueRemainingCapacity,
                              int availablePermits,
                              long handoffRetryCount,
                              long fallbackCount,
                              long abandonedCount,
                              String recoveryState,
                              long recoveryAttemptCount,
                              long recoverySuccessCount,
                              long recoveryFailureCount,
                              int recoveryConsecutiveFailures,
                              String recoveryMonitorState) {
        this.poolSize = poolSize;
        this.maximumPoolSize = maximumPoolSize;
        this.activeCount = activeCount;
        this.queueSize = queueSize;
        this.queueRemainingCapacity = queueRemainingCapacity;
        this.availablePermits = availablePermits;
        this.handoffRetryCount = handoffRetryCount;
        this.fallbackCount = fallbackCount;
        this.abandonedCount = abandonedCount;
        this.recoveryState = recoveryState;
        this.recoveryAttemptCount = recoveryAttemptCount;
        this.recoverySuccessCount = recoverySuccessCount;
        this.recoveryFailureCount = recoveryFailureCount;
        this.recoveryConsecutiveFailures = recoveryConsecutiveFailures;
        this.recoveryMonitorState = recoveryMonitorState;
    }

    public int getPoolSize() {
        return poolSize;
    }

    public int getMaximumPoolSize() {
        return maximumPoolSize;
    }

    public int getActiveCount() {
        return activeCount;
    }

    public int getQueueSize() {
        return queueSize;
    }

    public int getQueueRemainingCapacity() {
        return queueRemainingCapacity;
    }

    public int getAvailablePermits() {
        return availablePermits;
    }

    /** 完成执行器在入队/扩容竞态中回退到有界队列的累计次数。 */
    public long getHandoffRetryCount() {
        return handoffRetryCount;
    }

    /** 返回完成执行器不可用后在发布者线程兜底完成 Future 的累计次数。正常运行时该值应保持为 0。 */
    public long getFallbackCount() {
        return fallbackCount;
    }

    /** 强制停机或完成基础设施失效时被安全放弃、未执行用户回调的结果发布数。 */
    public long getAbandonedCount() {
        return abandonedCount;
    }

    public String getRecoveryState() {
        return recoveryState;
    }

    public long getRecoveryAttemptCount() {
        return recoveryAttemptCount;
    }

    public long getRecoverySuccessCount() {
        return recoverySuccessCount;
    }

    public long getRecoveryFailureCount() {
        return recoveryFailureCount;
    }

    public int getRecoveryConsecutiveFailures() {
        return recoveryConsecutiveFailures;
    }

    /** 全局巡检状态：RUNNING、STALLED、STRANDED、FAILED、CANCELLED 或 UNAVAILABLE。 */
    public String getRecoveryMonitorState() {
        return recoveryMonitorState;
    }
}
