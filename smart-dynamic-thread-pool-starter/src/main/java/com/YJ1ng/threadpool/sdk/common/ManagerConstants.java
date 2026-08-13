package com.YJ1ng.threadpool.sdk.common;

/** 管理器内部硬上限与默认值。 */
public final class ManagerConstants {

    private ManagerConstants() {
    }

    public static final int COMPLETION_CORE_THREADS = 2;
    public static final int COMPLETION_MAX_THREADS = 4;
    public static final int MAX_COMPLETION_CAPACITY = 64;
    public static final int MAX_POOL_THREADS = 256;
    public static final int MAX_TOTAL_CORE_THREADS = MAX_COMPLETION_CAPACITY;
    public static final int MAX_QUEUE_CAPACITY = 10000;
    public static final int MAX_TIMEOUT_SCHEDULER_THREADS = 16;
    public static final long COMPLETION_KEEP_ALIVE_SECONDS = 60L;
    public static final long RECOVERY_INTERVAL_MILLIS = 1000L;
}
