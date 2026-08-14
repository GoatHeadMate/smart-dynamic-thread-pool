package com.YJ1ng.threadpool.sdk.domain.model.entity;

/**
 * 线程池配置实体对象（管理台侧，与 starter 侧字段保持一致，保证 Redis 数据可互通）。
 */
public class ThreadPoolConfigEntity {

    private String appName;
    private String threadPoolName;
    private int corePoolSize;
    private int maximumPoolSize;
    private int queueCapacity;
    private int activeCount;
    private int poolSize;
    private String queueType;
    private boolean queueResizable;
    private int queueSize;
    private int remainingCapacity;

    public ThreadPoolConfigEntity() {
    }

    public ThreadPoolConfigEntity(String appName, String threadPoolName) {
        this.appName = appName;
        this.threadPoolName = threadPoolName;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getThreadPoolName() {
        return threadPoolName;
    }

    public void setThreadPoolName(String threadPoolName) {
        this.threadPoolName = threadPoolName;
    }

    public int getCorePoolSize() {
        return corePoolSize;
    }

    public void setCorePoolSize(int corePoolSize) {
        this.corePoolSize = corePoolSize;
    }

    public int getMaximumPoolSize() {
        return maximumPoolSize;
    }

    public void setMaximumPoolSize(int maximumPoolSize) {
        this.maximumPoolSize = maximumPoolSize;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
        this.queueCapacity = queueCapacity;
    }

    public int getActiveCount() {
        return activeCount;
    }

    public void setActiveCount(int activeCount) {
        this.activeCount = activeCount;
    }

    public int getPoolSize() {
        return poolSize;
    }

    public void setPoolSize(int poolSize) {
        this.poolSize = poolSize;
    }

    public String getQueueType() {
        return queueType;
    }

    public void setQueueType(String queueType) {
        this.queueType = queueType;
    }

    public boolean isQueueResizable() {
        return queueResizable;
    }

    public void setQueueResizable(boolean queueResizable) {
        this.queueResizable = queueResizable;
    }

    public int getQueueSize() {
        return queueSize;
    }

    public void setQueueSize(int queueSize) {
        this.queueSize = queueSize;
    }

    public int getRemainingCapacity() {
        return remainingCapacity;
    }

    public void setRemainingCapacity(int remainingCapacity) {
        this.remainingCapacity = remainingCapacity;
    }

    @Override
    public String toString() {
        return "ThreadPoolConfigEntity{" +
                "appName='" + appName + '\'' +
                ", threadPoolName='" + threadPoolName + '\'' +
                ", corePoolSize=" + corePoolSize +
                ", maximumPoolSize=" + maximumPoolSize +
                ", queueCapacity=" + queueCapacity +
                ", activeCount=" + activeCount +
                ", poolSize=" + poolSize +
                ", queueType='" + queueType + '\'' +
                ", queueResizable=" + queueResizable +
                ", queueSize=" + queueSize +
                ", remainingCapacity=" + remainingCapacity +
                '}';
    }
}
