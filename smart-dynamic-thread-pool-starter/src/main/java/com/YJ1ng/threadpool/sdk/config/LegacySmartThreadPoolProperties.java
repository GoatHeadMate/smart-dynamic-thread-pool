package com.YJ1ng.threadpool.sdk.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/** 独立绑定原项目通用配置前缀 {@code smart.thread-pool.*} 的兼容类型。 */
@ConfigurationProperties(prefix = "smart.thread-pool")
public class LegacySmartThreadPoolProperties {

    private long shutdownAwaitMillis = 60000L;
    private int timeoutSchedulerThreads = 1;
    private int completionCapacity = 0;
    private DynamicThreadPoolAutoProperties.PerformanceProperties performance =
            new DynamicThreadPoolAutoProperties.PerformanceProperties();
    /**
     * The generic component must also start in an ordinary Tomcat JVM. A
     * container-managed factory can still be required explicitly when the
     * application is deployed to a Jakarta Concurrency capable container.
     */
    private boolean requireManagedThreadFactory = false;
    private boolean requireManagedScheduledExecutor = false;
    private String managedThreadFactoryJndi = "java:comp/DefaultManagedThreadFactory";
    private String managedScheduledExecutorJndi =
            "java:comp/DefaultManagedScheduledExecutorService";
    private Map<String, DynamicThreadPoolAutoProperties.PoolConfig> pools = defaultPools();

    private static Map<String, DynamicThreadPoolAutoProperties.PoolConfig> defaultPools() {
        Map<String, DynamicThreadPoolAutoProperties.PoolConfig> defaults =
                new LinkedHashMap<String, DynamicThreadPoolAutoProperties.PoolConfig>();
        Map<String, DynamicThreadPoolAutoProperties.PoolConfig> source =
                DynamicThreadPoolAutoProperties.defaultPools();
        for (Map.Entry<String, DynamicThreadPoolAutoProperties.PoolConfig> entry : source.entrySet()) {
            DynamicThreadPoolAutoProperties.PoolConfig sourceConfig = entry.getValue();
            DynamicThreadPoolAutoProperties.PoolConfig copy =
                    new DynamicThreadPoolAutoProperties.PoolConfig();
            copy.setCoreSize(sourceConfig.getCoreSize());
            copy.setMaxSize(sourceConfig.getMaxSize());
            copy.setQueueCapacity(sourceConfig.getQueueCapacity());
            copy.setQueueType(sourceConfig.getQueueType());
            copy.setKeepAliveSeconds(sourceConfig.getKeepAliveSeconds());
            copy.setDefaultTimeoutMillis(sourceConfig.getDefaultTimeoutMillis());
            copy.setAllowCoreThreadTimeout(sourceConfig.isAllowCoreThreadTimeout());
            copy.setThreadNamePrefix(sourceConfig.getThreadNamePrefix());
            defaults.put(entry.getKey(), copy);
        }
        return defaults;
    }

    public long getShutdownAwaitMillis() { return shutdownAwaitMillis; }
    public void setShutdownAwaitMillis(long value) { shutdownAwaitMillis = value; }
    public int getTimeoutSchedulerThreads() { return timeoutSchedulerThreads; }
    public void setTimeoutSchedulerThreads(int value) { timeoutSchedulerThreads = value; }
    public int getCompletionCapacity() { return completionCapacity; }
    public void setCompletionCapacity(int value) { completionCapacity = value; }
    public DynamicThreadPoolAutoProperties.PerformanceProperties getPerformance() { return performance; }
    public void setPerformance(DynamicThreadPoolAutoProperties.PerformanceProperties value) {
        performance = value == null
                ? new DynamicThreadPoolAutoProperties.PerformanceProperties() : value;
    }
    public boolean isRequireManagedThreadFactory() { return requireManagedThreadFactory; }
    public void setRequireManagedThreadFactory(boolean value) { requireManagedThreadFactory = value; }
    public boolean isRequireManagedScheduledExecutor() { return requireManagedScheduledExecutor; }
    public void setRequireManagedScheduledExecutor(boolean value) { requireManagedScheduledExecutor = value; }
    public String getManagedThreadFactoryJndi() { return managedThreadFactoryJndi; }
    public void setManagedThreadFactoryJndi(String value) { managedThreadFactoryJndi = value; }
    public String getManagedScheduledExecutorJndi() { return managedScheduledExecutorJndi; }
    public void setManagedScheduledExecutorJndi(String value) { managedScheduledExecutorJndi = value; }
    public Map<String, DynamicThreadPoolAutoProperties.PoolConfig> getPools() { return pools; }
    public void setPools(Map<String, DynamicThreadPoolAutoProperties.PoolConfig> value) { pools = value; }
}
