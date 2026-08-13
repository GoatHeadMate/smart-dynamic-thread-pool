package com.YJ1ng.threadpool.sdk.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 由策略引擎转换而来的受控动作请求，不接受脚本或任意执行器。 */
public final class RecoveryActionRequest {
    private final String commandId;
    private final RecoveryAction action;
    private final String poolName;
    private final String taskKey;
    private final String taskKeyHash;
    private final int coreSize;
    private final int maxSize;
    private final int queueCapacity;
    private final long ttlMillis;
    private final long overdueMillis;
    private final long expectedConfigVersion;
    private final Map<String, String> parameters;

    private RecoveryActionRequest(Builder builder) {
        this.commandId = builder.commandId;
        this.action = builder.action;
        this.poolName = builder.poolName;
        this.taskKey = builder.taskKey;
        this.taskKeyHash = builder.taskKeyHash;
        this.coreSize = builder.coreSize;
        this.maxSize = builder.maxSize;
        this.queueCapacity = builder.queueCapacity;
        this.ttlMillis = builder.ttlMillis;
        this.overdueMillis = builder.overdueMillis;
        this.expectedConfigVersion = builder.expectedConfigVersion;
        this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(builder.parameters));
    }

    public static Builder builder(RecoveryAction action) {
        return new Builder(action);
    }

    public String getCommandId() { return commandId; }
    public RecoveryAction getAction() { return action; }
    public String getPoolName() { return poolName; }
    public String getTaskKey() { return taskKey; }
    public String getTaskKeyHash() { return taskKeyHash; }
    public int getCoreSize() { return coreSize; }
    public int getMaxSize() { return maxSize; }
    public int getQueueCapacity() { return queueCapacity; }
    public long getTtlMillis() { return ttlMillis; }
    public long getOverdueMillis() { return overdueMillis; }
    public long getExpectedConfigVersion() { return expectedConfigVersion; }
    public Map<String, String> getParameters() { return parameters; }

    public static final class Builder {
        private final RecoveryAction action;
        private String commandId;
        private String poolName;
        private String taskKey;
        private String taskKeyHash;
        private int coreSize;
        private int maxSize;
        private int queueCapacity;
        private long ttlMillis;
        private long overdueMillis;
        private long expectedConfigVersion = -1L;
        private final Map<String, String> parameters = new LinkedHashMap<>();

        private Builder(RecoveryAction action) {
            if (action == null) {
                throw new IllegalArgumentException("recovery action must not be null");
            }
            this.action = action;
        }

        public Builder commandId(String commandId) { this.commandId = commandId; return this; }
        public Builder poolName(String poolName) { this.poolName = poolName; return this; }
        public Builder taskKey(String taskKey) { this.taskKey = taskKey; return this; }
        public Builder taskKeyHash(String taskKeyHash) { this.taskKeyHash = taskKeyHash; return this; }
        public Builder coreSize(int coreSize) { this.coreSize = coreSize; return this; }
        public Builder maxSize(int maxSize) { this.maxSize = maxSize; return this; }
        public Builder queueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; return this; }
        public Builder ttlMillis(long ttlMillis) { this.ttlMillis = ttlMillis; return this; }
        public Builder overdueMillis(long overdueMillis) { this.overdueMillis = overdueMillis; return this; }
        public Builder expectedConfigVersion(long expectedConfigVersion) {
            this.expectedConfigVersion = expectedConfigVersion;
            return this;
        }
        public Builder parameter(String key, String value) {
            if (key != null && value != null) {
                this.parameters.put(key, value);
            }
            return this;
        }
        public Builder parameters(Map<String, String> values) {
            if (values != null) {
                values.forEach(this::parameter);
            }
            return this;
        }
        public RecoveryActionRequest build() { return new RecoveryActionRequest(this); }
    }
}
