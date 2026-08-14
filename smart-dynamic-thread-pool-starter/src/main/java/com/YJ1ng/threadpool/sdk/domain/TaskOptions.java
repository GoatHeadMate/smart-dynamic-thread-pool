package com.YJ1ng.threadpool.sdk.domain;

/**
 * 单次任务配置，使用 Builder 构造，避免多个含义不清的参数。
 *
 * <p>业务 Key 的防重范围是「当前线程池 + 当前 JVM」，不提供跨节点分布式防重。</p>
 */
public final class TaskOptions {

    private static final TaskOptions DEFAULTS = new TaskOptions(new Builder());

    private final String taskName;
    private final String taskKey;
    private final Long timeoutMillis;
    private final String taskType;
    private final String downstream;
    private final TaskPriority priority;
    private final boolean idempotent;
    private final boolean safeToCancelWhileQueued;
    private final boolean safeToInterruptWhenRunning;

    private TaskOptions(Builder builder) {
        this.taskName = builder.taskName;
        this.taskKey = builder.taskKey;
        this.timeoutMillis = builder.timeoutMillis;
        this.taskType = builder.taskType;
        this.downstream = builder.downstream;
        this.priority = builder.priority;
        this.idempotent = builder.idempotent;
        this.safeToCancelWhileQueued = builder.safeToCancelWhileQueued;
        this.safeToInterruptWhenRunning = builder.safeToInterruptWhenRunning;
    }

    /** 创建一个不带任务名称、业务 Key 和单任务超时覆盖值的 Builder。 */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 获取没有任务级覆盖项的不可变默认配置。
     * 仅供框架内部复用；调用方需要配置字段时仍应使用 {@link #builder()}。
     */
    public static TaskOptions defaults() {
        return DEFAULTS;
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

    /** 任务类型，仅用于诊断和策略匹配，不会执行该字符串。 */
    public String getTaskType() {
        return taskType;
    }

    /** 任务依赖的下游名称，可为空。 */
    public String getDownstream() {
        return downstream;
    }

    /** 故障准入控制使用的优先级。 */
    public TaskPriority getPriority() {
        return priority;
    }

    public boolean isIdempotent() {
        return idempotent;
    }

    public boolean isSafeToCancelWhileQueued() {
        return safeToCancelWhileQueued;
    }

    public boolean isSafeToInterruptWhenRunning() {
        return safeToInterruptWhenRunning;
    }

    public static final class Builder {
        private String taskName;
        private String taskKey;
        private Long timeoutMillis;
        private String taskType;
        private String downstream;
        private TaskPriority priority = TaskPriority.NORMAL;
        private boolean idempotent;
        private boolean safeToCancelWhileQueued;
        private boolean safeToInterruptWhenRunning;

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

        /** 设置用于诊断的稳定任务类型标识。 */
        public Builder taskType(String taskType) {
            this.taskType = taskType;
            return this;
        }

        /** 设置任务依赖的下游标识。 */
        public Builder downstream(String downstream) {
            this.downstream = downstream;
            return this;
        }

        /** 设置准入控制优先级；未设置时为 NORMAL。 */
        public Builder priority(TaskPriority priority) {
            this.priority = priority == null ? TaskPriority.NORMAL : priority;
            return this;
        }

        /** 声明任务是否幂等；该声明仍需经过控制面策略校验。 */
        public Builder idempotent(boolean idempotent) {
            this.idempotent = idempotent;
            return this;
        }

        /** 声明排队态任务是否可以被自动取消。 */
        public Builder safeToCancelWhileQueued(boolean safe) {
            this.safeToCancelWhileQueued = safe;
            return this;
        }

        /** 声明运行态任务是否可以被自动中断。默认 false。 */
        public Builder safeToInterruptWhenRunning(boolean safe) {
            this.safeToInterruptWhenRunning = safe;
            return this;
        }

        /** 根据当前 Builder 状态创建不可变任务配置。 */
        public TaskOptions build() {
            return new TaskOptions(this);
        }
    }
}
