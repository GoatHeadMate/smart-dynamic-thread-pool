package com.YJ1ng.threadpool.sdk.domain;

/**
 * 线程池只读运行快照，可用于日志、健康检查、运维页面或 Actuator 端点。
 *
 * <p>各字段是查询期间分别采集的近似值，不构成同一时刻的事务性视图。</p>
 */
public final class PoolSnapshot {

    private final String poolName;
    private final int corePoolSize;
    private final int maximumPoolSize;
    private final int poolSize;
    private final int activeCount;
    private final String queueType;
    private final boolean queueResizable;
    private final int queueSize;
    private final int queueCapacity;
    private final int queueRemainingCapacity;
    private final int completionCapacity;
    private final int completionAvailablePermits;
    private final long completedTaskCount;
    private final long acceptedTaskCount;
    private final long rejectedTaskCount;
    private final long failedTaskCount;
    private final long timedOutTaskCount;
    private final String recoveryState;
    private final int recoveryConsecutiveFailures;
    private final long recoveryAttemptCount;
    private final long recoverySuccessCount;
    private final long recoveryFailureCount;

    public PoolSnapshot(String poolName,
                        int corePoolSize,
                        int maximumPoolSize,
                        int poolSize,
                        int activeCount,
                        String queueType,
                        int queueSize,
                        int queueCapacity,
                        int queueRemainingCapacity,
                        int completionCapacity,
                        int completionAvailablePermits,
                        long completedTaskCount,
                        long acceptedTaskCount,
                        long rejectedTaskCount,
                        long failedTaskCount,
                        long timedOutTaskCount,
                        String recoveryState,
                        int recoveryConsecutiveFailures) {
        this(poolName, corePoolSize, maximumPoolSize, poolSize, activeCount, queueType,
                queueSize, queueCapacity, queueRemainingCapacity, completionCapacity,
                completionAvailablePermits, completedTaskCount, acceptedTaskCount,
                rejectedTaskCount, failedTaskCount, timedOutTaskCount, recoveryState,
                recoveryConsecutiveFailures, 0L, 0L, 0L);
    }

    public PoolSnapshot(String poolName,
                        int corePoolSize,
                        int maximumPoolSize,
                        int poolSize,
                        int activeCount,
                        String queueType,
                        int queueSize,
                        int queueCapacity,
                        int queueRemainingCapacity,
                        int completionCapacity,
                        int completionAvailablePermits,
                        long completedTaskCount,
                        long acceptedTaskCount,
                        long rejectedTaskCount,
                        long failedTaskCount,
                        long timedOutTaskCount,
                        String recoveryState,
                        int recoveryConsecutiveFailures,
                        long recoveryAttemptCount,
                        long recoverySuccessCount,
                        long recoveryFailureCount) {
        this.poolName = poolName;
        this.corePoolSize = corePoolSize;
        this.maximumPoolSize = maximumPoolSize;
        this.poolSize = poolSize;
        this.activeCount = activeCount;
        this.queueType = queueType;
        this.queueResizable = "RESIZABLE".equals(queueType)
                || "ResizableCapacityLinkedBlockingQueue".equals(queueType)
                || "PermitResizableBlockingQueue".equals(queueType);
        this.queueSize = queueSize;
        this.queueCapacity = queueCapacity;
        this.queueRemainingCapacity = queueRemainingCapacity;
        this.completionCapacity = completionCapacity;
        this.completionAvailablePermits = completionAvailablePermits;
        this.completedTaskCount = completedTaskCount;
        this.acceptedTaskCount = acceptedTaskCount;
        this.rejectedTaskCount = rejectedTaskCount;
        this.failedTaskCount = failedTaskCount;
        this.timedOutTaskCount = timedOutTaskCount;
        this.recoveryState = recoveryState;
        this.recoveryConsecutiveFailures = recoveryConsecutiveFailures;
        this.recoveryAttemptCount = recoveryAttemptCount;
        this.recoverySuccessCount = recoverySuccessCount;
        this.recoveryFailureCount = recoveryFailureCount;
    }

    public String getPoolName() {
        return poolName;
    }

    public int getCorePoolSize() {
        return corePoolSize;
    }

    public int getMaximumPoolSize() {
        return maximumPoolSize;
    }

    public int getPoolSize() {
        return poolSize;
    }

    public int getActiveCount() {
        return activeCount;
    }

    public String getQueueType() {
        return queueType;
    }

    /** 是否允许在不替换执行器的前提下在线调整队列容量。 */
    public boolean isQueueResizable() {
        return queueResizable;
    }

    public int getQueueSize() {
        return queueSize;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public int getQueueRemainingCapacity() {
        return queueRemainingCapacity;
    }

    public int getCompletionCapacity() {
        return completionCapacity;
    }

    public int getCompletionAvailablePermits() {
        return completionAvailablePermits;
    }

    public long getCompletedTaskCount() {
        return completedTaskCount;
    }

    public long getAcceptedTaskCount() {
        return acceptedTaskCount;
    }

    public long getRejectedTaskCount() {
        return rejectedTaskCount;
    }

    public long getFailedTaskCount() {
        return failedTaskCount;
    }

    public long getTimedOutTaskCount() {
        return timedOutTaskCount;
    }

    public String getRecoveryState() {
        return recoveryState;
    }

    public int getRecoveryConsecutiveFailures() {
        return recoveryConsecutiveFailures;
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
}
