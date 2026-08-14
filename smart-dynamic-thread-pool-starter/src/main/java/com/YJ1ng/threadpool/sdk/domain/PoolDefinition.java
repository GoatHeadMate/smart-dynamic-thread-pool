package com.YJ1ng.threadpool.sdk.domain;

/** 单个命名线程池的配置定义（与 Spring 配置解耦的不可变值对象）。 */
public final class PoolDefinition {

    public final String name;
    public final int coreSize;
    public final int maxSize;
    public final int queueCapacity;
    public final QueueType queueType;
    public final long keepAliveSeconds;
    public final long defaultTimeoutMillis;
    public final boolean allowCoreThreadTimeout;
    public final String threadNamePrefix;

    public PoolDefinition(String name,
                          int coreSize,
                          int maxSize,
                          int queueCapacity,
                          long keepAliveSeconds,
                          long defaultTimeoutMillis,
                          boolean allowCoreThreadTimeout,
                          String threadNamePrefix) {
        this(name, coreSize, maxSize, queueCapacity, QueueType.RESIZABLE,
                keepAliveSeconds, defaultTimeoutMillis, allowCoreThreadTimeout, threadNamePrefix);
    }

    public PoolDefinition(String name,
                          int coreSize,
                          int maxSize,
                          int queueCapacity,
                          QueueType queueType,
                          long keepAliveSeconds,
                          long defaultTimeoutMillis,
                          boolean allowCoreThreadTimeout,
                          String threadNamePrefix) {
        this.name = name;
        this.coreSize = coreSize;
        this.maxSize = maxSize;
        this.queueCapacity = queueCapacity;
        this.queueType = queueType == null ? QueueType.RESIZABLE : queueType;
        this.keepAliveSeconds = keepAliveSeconds;
        this.defaultTimeoutMillis = defaultTimeoutMillis;
        this.allowCoreThreadTimeout = allowCoreThreadTimeout;
        this.threadNamePrefix = threadNamePrefix;
    }
}
