package com.YJ1ng.threadpool.sdk.domain;

/**
 * 单次任务配置，使用 Builder 构造，避免多个含义不清的参数。
 *
 * <p>业务 Key 的防重范围是「当前线程池 + 当前 JVM」，不提供跨节点分布式防重。</p>
 */
public final class TaskOptions {

    private final String taskName;
    private final String taskKey;
    private final Long timeoutMillis;

    private TaskOptions(Builder builder) {
        this.taskName = builder.taskName;
        this.taskKey = builder.taskKey;
        this.timeoutMillis = builder.timeoutMillis;
    }

    /** 创建一个不带任务名称、业务 Key 和单任务超时覆盖值的 Builder。 */
    public static Builder builder() {
        return new Builder();
    }

    /** 空值或空白值在提交时转换为 {@code anonymous-task}。 */
    public String getTaskName() {
        return taskName;
    }

    /** 空值或空白值表示不启用业务 Key 防重。 */
    public String getTaskKey() {
        return taskKey;
    }

    /**
     * 获取任务超时覆盖值，单位毫秒。
     * null 使用线程池默认值，0 表示禁用本任务的超时监控；排队等待时间计入超时。
     */
    public Long getTimeoutMillis() {
        return timeoutMillis;
    }

    public static final class Builder {
        private String taskName;
        private String taskKey;
        private Long timeoutMillis;

        private Builder() {
        }

        /** 设置日志和监控使用的任务名称；空值或空白值使用默认名称。 */
        public Builder taskName(String taskName) {
            this.taskName = taskName;
            return this;
        }

        /** 设置当前线程池、当前 JVM 范围内的业务防重 Key；空值或空白值表示不防重。 */
        public Builder taskKey(String taskKey) {
            this.taskKey = taskKey;
            return this;
        }

        /**
         * 覆盖线程池默认任务超时，单位毫秒；0 表示禁用超时监控。
         * 超时包含排队时间，触发后只请求中断，不能强制终止任务。
         *
         * @throws IllegalArgumentException 当超时小于 0 时抛出
         */
        public Builder timeoutMillis(long timeoutMillis) {
            if (timeoutMillis < 0L) {
                throw new IllegalArgumentException("timeoutMillis must be greater than or equal to zero");
            }
            this.timeoutMillis = timeoutMillis;
            return this;
        }

        /** 根据当前 Builder 状态创建不可变任务配置。 */
        public TaskOptions build() {
            return new TaskOptions(this);
        }
    }
}
