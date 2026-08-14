package com.YJ1ng.threadpool.sdk.common;

/** 管理器内部硬上限与默认值。 */
public final class ManagerConstants {

    private ManagerConstants() {
    }

    public static final int COMPLETION_CORE_THREADS = 2;
    public static final int COMPLETION_MAX_THREADS = 4;
    /**
     * 结果发布的全局硬上限。实际默认容量按所有业务池的 maxSize + queueCapacity 推导，
     * 避免旧的 64 固定值在大队列配置下提前拒绝任务。
     */
    public static final int MAX_COMPLETION_CAPACITY = 65536;
    public static final int MAX_POOL_THREADS = 256;
    /** 业务核心线程总量继续独立限制，不能因提高结果发布容量而无界创建线程。 */
    public static final int MAX_TOTAL_CORE_THREADS = 64;
    public static final int MAX_QUEUE_CAPACITY = 10000;
    public static final int MAX_TIMEOUT_SCHEDULER_THREADS = 16;
    public static final long COMPLETION_KEEP_ALIVE_SECONDS = 60L;
    public static final long RECOVERY_INTERVAL_MILLIS = 1000L;
}
