package com.YJ1ng.threadpool.sdk.config;

import com.YJ1ng.threadpool.sdk.domain.QueueType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 动态线程池配置对象，前缀为 {@code dynamic.thread.pool}。
 *
 * <p>配置在应用启动时由管理器读取并深复制；运行期修改本对象不会影响已创建的线程池。
 * 线程池的 core / max / queue 可通过管理台在运行期动态调整。</p>
 */
@ConfigurationProperties(prefix = "dynamic.thread.pool")
public class DynamicThreadPoolAutoProperties {

    /** 是否启用动态调整层（Redis 注册中心）；关闭后管理器仍独立可用，仅无动态调整与上报。 */
    private boolean enabled = false;

    /** 停止时等待所有线程池结束的总时间，单位毫秒。 */
    private long shutdownAwaitMillis = 60000L;

    /** 专门负责触发任务超时检查的调度线程数，允许范围 1 至 16。 */
    private int timeoutSchedulerThreads = 1;

    /**
     * 结果发布许可总容量。0 表示按所有线程池的 maxSize + queueCapacity 自动推导；
     * 正数用于显式限制进程内尚未发布结果的任务数量。
     */
    private int completionCapacity = 0;

    /** 性能实验和队列后端配置。默认保持当前锁式可伸缩队列。 */
    private PerformanceProperties performance = new PerformanceProperties();

    /** 内部周期巡检超过该时间未完成一轮时标记为 STALLED。 */
    private long monitorStallMillis = 30000L;

    /** 父子任务作用域和阻塞等待方向保护。 */
    private TaskRelationshipProperties taskRelationship = new TaskRelationshipProperties();

    /**
     * 线程资源查找失败时是否必须阻止启动。默认关闭，以便同一构件同时支持 Tomcat 和 TongWeb：
     * TongWeb 中自动使用标准 JNDI 受管资源，Tomcat 中回退到由 Starter 管理的本地线程。
     */
    private boolean requireManagedThreadFactory = false;

    /** 是否强制要求受管恢复/上报调度器；默认关闭以兼容普通 Tomcat。 */
    private boolean requireManagedScheduledExecutor = false;

    /** TongWeb 标准受管线程工厂 JNDI 名称。 */
    private String managedThreadFactoryJndi = "java:comp/DefaultManagedThreadFactory";

    /** TongWeb 标准受管调度器 JNDI 名称。 */
    private String managedScheduledExecutorJndi =
            "java:comp/DefaultManagedScheduledExecutorService";

    /** Redis 注册中心配置。 */
    private RedisConfig redis = new RedisConfig();

    /** 线程池名称与线程池参数的映射。 */
    private Map<String, PoolConfig> pools = new LinkedHashMap<String, PoolConfig>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getShutdownAwaitMillis() {
        return shutdownAwaitMillis;
    }

    public void setShutdownAwaitMillis(long shutdownAwaitMillis) {
        this.shutdownAwaitMillis = shutdownAwaitMillis;
    }

    public int getTimeoutSchedulerThreads() {
        return timeoutSchedulerThreads;
    }

    public void setTimeoutSchedulerThreads(int timeoutSchedulerThreads) {
        this.timeoutSchedulerThreads = timeoutSchedulerThreads;
    }

    public int getCompletionCapacity() {
        return completionCapacity;
    }

    public void setCompletionCapacity(int completionCapacity) {
        this.completionCapacity = completionCapacity;
    }

    public PerformanceProperties getPerformance() {
        return performance;
    }

    public void setPerformance(PerformanceProperties performance) {
        this.performance = performance == null ? new PerformanceProperties() : performance;
    }

    public long getMonitorStallMillis() {
        return monitorStallMillis;
    }

    public void setMonitorStallMillis(long monitorStallMillis) {
        this.monitorStallMillis = monitorStallMillis;
    }

    public TaskRelationshipProperties getTaskRelationship() {
        return taskRelationship;
    }

    public void setTaskRelationship(TaskRelationshipProperties taskRelationship) {
        this.taskRelationship = taskRelationship == null
                ? new TaskRelationshipProperties() : taskRelationship;
    }

    public boolean isRequireManagedThreadFactory() {
        return requireManagedThreadFactory;
    }

    public void setRequireManagedThreadFactory(boolean requireManagedThreadFactory) {
        this.requireManagedThreadFactory = requireManagedThreadFactory;
    }

    public boolean isRequireManagedScheduledExecutor() {
        return requireManagedScheduledExecutor;
    }

    public void setRequireManagedScheduledExecutor(boolean requireManagedScheduledExecutor) {
        this.requireManagedScheduledExecutor = requireManagedScheduledExecutor;
    }

    public String getManagedThreadFactoryJndi() {
        return managedThreadFactoryJndi;
    }

    public void setManagedThreadFactoryJndi(String managedThreadFactoryJndi) {
        this.managedThreadFactoryJndi = managedThreadFactoryJndi;
    }

    public String getManagedScheduledExecutorJndi() {
        return managedScheduledExecutorJndi;
    }

    public void setManagedScheduledExecutorJndi(String managedScheduledExecutorJndi) {
        this.managedScheduledExecutorJndi = managedScheduledExecutorJndi;
    }

    public RedisConfig getRedis() {
        return redis;
    }

    public void setRedis(RedisConfig redis) {
        this.redis = redis;
    }

    public Map<String, PoolConfig> getPools() {
        return pools;
    }

    public void setPools(Map<String, PoolConfig> pools) {
        this.pools = pools;
    }

    /** 与原始 SmartThreadPoolUtil 保持默认业务池兼容；显式配置 pools 时完全使用显式配置。 */
    public static Map<String, PoolConfig> defaultPools() {
        Map<String, PoolConfig> defaults = new LinkedHashMap<String, PoolConfig>();

        PoolConfig coordinator = new PoolConfig();
        coordinator.setCoreSize(2);
        coordinator.setMaxSize(2);
        coordinator.setQueueCapacity(4);
        coordinator.setDefaultTimeoutMillis(0L);
        coordinator.setThreadNamePrefix("smart-coordinator-");
        defaults.put("smart-coordinator", coordinator);

        PoolConfig worker = new PoolConfig();
        worker.setCoreSize(5);
        worker.setMaxSize(5);
        worker.setQueueCapacity(20);
        worker.setDefaultTimeoutMillis(120000L);
        worker.setThreadNamePrefix("smart-worker-");
        defaults.put("smart-worker", worker);
        return defaults;
    }

    /** Redis 注册中心连接配置。 */
    public static class RedisConfig {
        private String host = "localhost";
        private int port = 6379;
        private String password;
        private int poolSize = 64;
        private int minIdleSize = 10;
        private int idleTimeout = 10000;
        private int connectTimeout = 10000;
        private int retryAttempts = 3;
        private int retryInterval = 1000;
        private int pingInterval = 0;
        private boolean keepAlive = true;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getPoolSize() {
            return poolSize;
        }

        public void setPoolSize(int poolSize) {
            this.poolSize = poolSize;
        }

        public int getMinIdleSize() {
            return minIdleSize;
        }

        public void setMinIdleSize(int minIdleSize) {
            this.minIdleSize = minIdleSize;
        }

        public int getIdleTimeout() {
            return idleTimeout;
        }

        public void setIdleTimeout(int idleTimeout) {
            this.idleTimeout = idleTimeout;
        }

        public int getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(int connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public int getRetryAttempts() {
            return retryAttempts;
        }

        public void setRetryAttempts(int retryAttempts) {
            this.retryAttempts = retryAttempts;
        }

        public int getRetryInterval() {
            return retryInterval;
        }

        public void setRetryInterval(int retryInterval) {
            this.retryInterval = retryInterval;
        }

        public int getPingInterval() {
            return pingInterval;
        }

        public void setPingInterval(int pingInterval) {
            this.pingInterval = pingInterval;
        }

        public boolean isKeepAlive() {
            return keepAlive;
        }

        public void setKeepAlive(boolean keepAlive) {
            this.keepAlive = keepAlive;
        }
    }

    /** 单个命名线程池的配置。 */
    public static class PoolConfig {
        private int coreSize = 2;
        private int maxSize = 4;
        private int queueCapacity = 20;
        private QueueType queueType = QueueType.RESIZABLE;
        private long keepAliveSeconds = 60L;
        private long defaultTimeoutMillis = 0L;
        private boolean allowCoreThreadTimeout = false;
        private String threadNamePrefix;

        public int getCoreSize() {
            return coreSize;
        }

        public void setCoreSize(int coreSize) {
            this.coreSize = coreSize;
        }

        public int getMaxSize() {
            return maxSize;
        }

        public void setMaxSize(int maxSize) {
            this.maxSize = maxSize;
        }

        public int getQueueCapacity() {
            return queueCapacity;
        }

        public void setQueueCapacity(int queueCapacity) {
            this.queueCapacity = queueCapacity;
        }

        public QueueType getQueueType() {
            return queueType;
        }

        public void setQueueType(QueueType queueType) {
            this.queueType = queueType == null ? QueueType.RESIZABLE : queueType;
        }

        public long getKeepAliveSeconds() {
            return keepAliveSeconds;
        }

        public void setKeepAliveSeconds(long keepAliveSeconds) {
            this.keepAliveSeconds = keepAliveSeconds;
        }

        public long getDefaultTimeoutMillis() {
            return defaultTimeoutMillis;
        }

        public void setDefaultTimeoutMillis(long defaultTimeoutMillis) {
            this.defaultTimeoutMillis = defaultTimeoutMillis;
        }

        public boolean isAllowCoreThreadTimeout() {
            return allowCoreThreadTimeout;
        }

        public void setAllowCoreThreadTimeout(boolean allowCoreThreadTimeout) {
            this.allowCoreThreadTimeout = allowCoreThreadTimeout;
        }

        public String getThreadNamePrefix() {
            return threadNamePrefix;
        }

        public void setThreadNamePrefix(String threadNamePrefix) {
            this.threadNamePrefix = threadNamePrefix;
        }
    }

    /** 仅控制可伸缩队列后端；ARRAY 池不受该选项影响。 */
    public static class PerformanceProperties {
        private String resizableQueueImplementation = "LOCKED";

        public String getResizableQueueImplementation() {
            return resizableQueueImplementation;
        }

        public void setResizableQueueImplementation(String resizableQueueImplementation) {
            this.resizableQueueImplementation = resizableQueueImplementation == null
                    ? "LOCKED" : resizableQueueImplementation;
        }
    }

    /**
     * 两项功能默认关闭，保持现有提交热路径与非结构化子任务语义。
     * 启用等待保护后，只允许列表中的同代池方向阻塞等待。
     */
    public static class TaskRelationshipProperties {
        private boolean parentChildScopeEnabled = false;
        private boolean blockingWaitProtectionEnabled = false;
        private List<String> allowedWaitDirections = new ArrayList<String>(
                Arrays.asList("smart-coordinator->smart-worker"));

        public boolean isParentChildScopeEnabled() {
            return parentChildScopeEnabled;
        }

        public void setParentChildScopeEnabled(boolean parentChildScopeEnabled) {
            this.parentChildScopeEnabled = parentChildScopeEnabled;
        }

        public boolean isBlockingWaitProtectionEnabled() {
            return blockingWaitProtectionEnabled;
        }

        public void setBlockingWaitProtectionEnabled(boolean blockingWaitProtectionEnabled) {
            this.blockingWaitProtectionEnabled = blockingWaitProtectionEnabled;
        }

        public List<String> getAllowedWaitDirections() {
            return allowedWaitDirections;
        }

        public void setAllowedWaitDirections(List<String> allowedWaitDirections) {
            this.allowedWaitDirections = allowedWaitDirections == null
                    ? new ArrayList<String>() : new ArrayList<String>(allowedWaitDirections);
        }
    }
}
