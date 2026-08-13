package com.YJ1ng.threadpool.sdk.service.impl;

/**
 * 线程池名称与业务 Key 组成的不可变内部标识。
 * 分字段比较，避免任意业务字符与字符串分隔符产生碰撞。
 */
final class TaskIdentity {

    private final String poolName;
    private final String taskKey;

    TaskIdentity(String poolName, String taskKey) {
        this.poolName = poolName;
        this.taskKey = taskKey;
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
        return poolName.equals(other.poolName) && taskKey.equals(other.taskKey);
    }

    @Override
    public int hashCode() {
        int result = poolName.hashCode();
        return 31 * result + taskKey.hashCode();
    }

    String getPoolName() {
        return poolName;
    }

    String getTaskKey() {
        return taskKey;
    }
}
