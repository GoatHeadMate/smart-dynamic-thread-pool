package com.YJ1ng.threadpool.sdk.service.impl;

/**
 * 线程池名称与业务 Key 组成的不可变内部标识。
 * 分字段比较，避免任意业务字符与字符串分隔符产生碰撞。
 */
final class TaskIdentity {

    private final String poolName;
    private final String taskKey;
    private final long anonymousTaskId;

    TaskIdentity(String poolName, String taskKey) {
        this(poolName, taskKey, 0L);
        if (taskKey == null) {
            throw new IllegalArgumentException("business task key must not be null");
        }
    }

    private TaskIdentity(String poolName, String taskKey, long anonymousTaskId) {
        this.poolName = poolName;
        this.taskKey = taskKey;
        this.anonymousTaskId = anonymousTaskId;
    }

    static TaskIdentity anonymous(String poolName, long anonymousTaskId) {
        return new TaskIdentity(poolName, null, anonymousTaskId);
    }

    @Override
    public boolean equals(Object candidate) {
        if (this == candidate) {
            return true;
        }
        if (!(candidate instanceof TaskIdentity)) {
            return false;
        }
        TaskIdentity other = (TaskIdentity) candidate;
        if (!poolName.equals(other.poolName)) {
            return false;
        }
        if (taskKey != null) {
            return taskKey.equals(other.taskKey);
        }
        return other.taskKey == null && anonymousTaskId == other.anonymousTaskId;
    }

    @Override
    public int hashCode() {
        int result = poolName.hashCode();
        if (taskKey != null) {
            return 31 * result + taskKey.hashCode();
        }
        return 31 * result + Long.hashCode(anonymousTaskId);
    }

    String getPoolName() {
        return poolName;
    }

    String getTaskKey() {
        return taskKey;
    }
}
