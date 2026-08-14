package com.YJ1ng.threadpool.sdk.config;

import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import com.YJ1ng.threadpool.sdk.service.impl.DynamicThreadPoolManagerImpl;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;
import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.service.impl.DynamicThreadPoolService;
import com.YJ1ng.threadpool.sdk.service.IDynamicThreadPoolService;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import com.YJ1ng.threadpool.sdk.register.RegistrySubscription;
import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;
import com.YJ1ng.threadpool.sdk.spi.ThreadFactoryProvider;
import com.YJ1ng.threadpool.sdk.trigger.job.ThreadPoolDataReportJob;
import com.YJ1ng.threadpool.sdk.trigger.listener.ThreadPoolConfigAdjustListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 动态线程池自动装配入口。
 *
 * <p>管理器（{@link DynamicThreadPoolManager}）始终创建；注册中心协调层仅在 enabled=true
 * 且存在 {@link IRegistry} 时激活。Redis 只是一个可选适配器，无注册中心时管理器仍独立可用。</p>
 */
@AutoConfiguration
@EnableConfigurationProperties({DynamicThreadPoolAutoProperties.class,
        LegacySmartThreadPoolProperties.class})
public class DynamicThreadPoolAutoConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicThreadPoolAutoConfig.class);

    @Bean
    @ConditionalOnMissingBean(DynamicThreadPoolManager.class)
    public DynamicThreadPoolManagerImpl dynamicThreadPoolManager(
            DynamicThreadPoolAutoProperties properties,
            LegacySmartThreadPoolProperties legacyProperties,
            ConfigurableEnvironment environment,
            ObjectProvider<ThreadFactoryProvider> threadFactoryProviders,
            ObjectProvider<ThreadContextCleaner> cleaners) {

        DynamicThreadPoolAutoProperties effectiveProperties = properties;
        boolean dynamicPrefixConfigured = properties.getPools() != null
                && !properties.getPools().isEmpty()
                || environment.containsProperty("dynamic.thread.pool.enabled")
                || environment.containsProperty("dynamic.thread.pool.shutdown-await-millis")
                || environment.containsProperty("dynamic.thread.pool.timeout-scheduler-threads")
                || environment.containsProperty("dynamic.thread.pool.completion-capacity")
                || environment.containsProperty("dynamic.thread.pool.monitor-stall-millis")
                || environment.containsProperty("dynamic.thread.pool.task-relationship")
                || environment.containsProperty(
                "dynamic.thread.pool.task-relationship.parent-child-scope-enabled")
                || environment.containsProperty(
                "dynamic.thread.pool.task-relationship.blocking-wait-protection-enabled")
                || environment.containsProperty(
                "dynamic.thread.pool.task-relationship.allowed-wait-directions")
                || environment.containsProperty("dynamic.thread.pool.performance")
                || environment.containsProperty(
                "dynamic.thread.pool.performance.resizable-queue-implementation")
                || environment.containsProperty("dynamic.thread.pool.require-managed-thread-factory")
                || environment.containsProperty("dynamic.thread.pool.require-managed-scheduled-executor")
                || environment.containsProperty("dynamic.thread.pool.managed-thread-factory-jndi")
                || environment.containsProperty("dynamic.thread.pool.managed-scheduled-executor-jndi")
                || environment.containsProperty("dynamic.thread.pool.redis.host")
                || environment.containsProperty("dynamic.thread.pool.pools");
        if (!dynamicPrefixConfigured) {
            effectiveProperties = toDynamicProperties(legacyProperties);
        }

        ThreadFactory managedThreadFactory = null;
        ThreadFactoryProvider provider = threadFactoryProviders.orderedStream().findFirst().orElse(null);
        if (provider != null) {
            try {
                managedThreadFactory = provider.getThreadFactory();
            } catch (RuntimeException failure) {
                LOGGER.warn("managed ThreadFactory provider failed; trying JNDI fallback: {}",
                        failure.toString());
            }
        }
        if (managedThreadFactory == null) {
            managedThreadFactory = lookupThreadFactory(effectiveProperties.getManagedThreadFactoryJndi());
        }
        if (managedThreadFactory == null && effectiveProperties.isRequireManagedThreadFactory()) {
            throw new IllegalStateException("required managed ThreadFactory is unavailable: "
                    + effectiveProperties.getManagedThreadFactoryJndi());
        }

        ScheduledExecutorService recoveryScheduler = null;
        boolean recoverySchedulerManaged = false;
        if (provider != null) {
            boolean ownershipKnown = false;
            try {
                recoveryScheduler = provider.getScheduledExecutorService();
            } catch (RuntimeException failure) {
                LOGGER.warn("managed ScheduledExecutorService provider failed; trying JNDI fallback: {}",
                        failure.toString());
            }
            if (recoveryScheduler != null) {
                try {
                    recoverySchedulerManaged = provider.isScheduledExecutorServiceManaged();
                    ownershipKnown = true;
                } catch (RuntimeException failure) {
                    LOGGER.warn("managed ScheduledExecutorService ownership check failed; ignoring provider scheduler and trying JNDI fallback: {}",
                            failure.toString());
                }
                if (!ownershipKnown) {
                    // The component cannot safely close an unclassified scheduler, and it
                    // must not silently assume that an application-server resource is local.
                    recoveryScheduler = null;
                }
            }
        }
        if (recoveryScheduler == null) {
            recoveryScheduler = lookupScheduledExecutor(effectiveProperties.getManagedScheduledExecutorJndi());
            recoverySchedulerManaged = recoveryScheduler != null;
        }
        if (recoveryScheduler == null && effectiveProperties.isRequireManagedScheduledExecutor()) {
            throw new IllegalStateException("required managed ScheduledExecutorService is unavailable: "
                    + effectiveProperties.getManagedScheduledExecutorJndi());
        }

        List<PoolDefinition> definitions = new ArrayList<PoolDefinition>();
        Map<String, DynamicThreadPoolAutoProperties.PoolConfig> configuredPools = effectiveProperties.getPools();
        if (configuredPools == null || configuredPools.isEmpty()) {
            configuredPools = DynamicThreadPoolAutoProperties.defaultPools();
        }
        for (Map.Entry<String, DynamicThreadPoolAutoProperties.PoolConfig> entry
                : configuredPools.entrySet()) {
            DynamicThreadPoolAutoProperties.PoolConfig config = entry.getValue();
            definitions.add(new PoolDefinition(
                    entry.getKey(),
                    config.getCoreSize(),
                    config.getMaxSize(),
                    config.getQueueCapacity(),
                    config.getQueueType(),
                    config.getKeepAliveSeconds(),
                    config.getDefaultTimeoutMillis(),
                    config.isAllowCoreThreadTimeout(),
                    config.getThreadNamePrefix()));
        }

        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                definitions,
                effectiveProperties.getShutdownAwaitMillis(),
                effectiveProperties.getTimeoutSchedulerThreads(),
                effectiveProperties.getCompletionCapacity(),
                managedThreadFactory,
                recoveryScheduler,
                recoverySchedulerManaged,
                ResizableQueueImplementation.parse(effectiveProperties.getPerformance()
                        .getResizableQueueImplementation()),
                effectiveProperties.getMonitorStallMillis(),
                TaskRelationshipPolicy.of(
                        effectiveProperties.getTaskRelationship().isParentChildScopeEnabled(),
                        effectiveProperties.getTaskRelationship().isBlockingWaitProtectionEnabled(),
                        effectiveProperties.getTaskRelationship().getAllowedWaitDirections()));
        manager.configureThreadContextCleaners(cleaners.orderedStream().toList());
        LOGGER.info("dynamic thread pool manager prepared: pools={}, managedThreadFactory={}",
                definitions.size(), managedThreadFactory != null);
        return manager;
    }

    private static DynamicThreadPoolAutoProperties toDynamicProperties(
            LegacySmartThreadPoolProperties legacy) {
        DynamicThreadPoolAutoProperties result = new DynamicThreadPoolAutoProperties();
        result.setEnabled(false);
        result.setShutdownAwaitMillis(legacy.getShutdownAwaitMillis());
        result.setTimeoutSchedulerThreads(legacy.getTimeoutSchedulerThreads());
        result.setCompletionCapacity(legacy.getCompletionCapacity());
        result.setPerformance(legacy.getPerformance());
        result.setRequireManagedThreadFactory(legacy.isRequireManagedThreadFactory());
        result.setRequireManagedScheduledExecutor(legacy.isRequireManagedScheduledExecutor());
        result.setManagedThreadFactoryJndi(legacy.getManagedThreadFactoryJndi());
        result.setManagedScheduledExecutorJndi(legacy.getManagedScheduledExecutorJndi());
        result.setPools(legacy.getPools());
        return result;
    }

    private static ThreadFactory lookupThreadFactory(String jndiName) {
        return ManagedResourceLookup.threadFactory(jndiName);
    }

    private static ScheduledExecutorService lookupScheduledExecutor(String jndiName) {
        return ManagedResourceLookup.scheduledExecutor(jndiName);
    }

    /** Generic registry integration; Redis is only one optional IRegistry implementation. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(prefix = "dynamic.thread.pool", name = "enabled",
            havingValue = "true", matchIfMissing = false)
    @ConditionalOnBean(IRegistry.class)
    static class RegistryConfiguration {

        @Bean
        DynamicThreadPoolService dynamicThreadPoolService(DynamicThreadPoolManager manager,
                                                          ConfigurableEnvironment environment,
                                                          IRegistry registry) {
            String applicationName = environment.getProperty("spring.application.name", "dynamic-thread-pool-app");
            return new DynamicThreadPoolService(applicationName, manager, registry);
        }

        @Bean
        ThreadPoolDataReportJob threadPoolDataReportJob(IDynamicThreadPoolService service, IRegistry registry) {
            return new ThreadPoolDataReportJob(service, registry);
        }

        @Bean
        ThreadPoolConfigAdjustListener threadPoolConfigAdjustListener(IDynamicThreadPoolService service,
                                                                      IRegistry registry) {
            return new ThreadPoolConfigAdjustListener(service, registry);
        }

        /**
         * Use the same provider/JNDI scheduler for Redis reporting when the container supplies one.
         * Without one, Spring's normal local scheduler remains the safe Tomcat fallback.
         */
        @Bean
        SchedulingConfigurer dynamicThreadPoolSchedulingConfigurer(
                DynamicThreadPoolAutoProperties properties,
                ObjectProvider<ThreadFactoryProvider> threadFactoryProviders) {
            return new SchedulingConfigurer() {
                @Override
                public void configureTasks(ScheduledTaskRegistrar registrar) {
                    ThreadFactoryProvider provider = threadFactoryProviders.orderedStream()
                            .findFirst().orElse(null);
                    ScheduledExecutorService scheduler = null;
                    if (provider != null) {
                        try {
                            scheduler = provider.getScheduledExecutorService();
                            if (scheduler != null && !provider.isScheduledExecutorServiceManaged()) {
                                scheduler = null;
                            }
                        } catch (RuntimeException failure) {
                            LOGGER.warn("scheduled reporting provider failed or ownership was unknown: {}",
                                    failure.toString());
                            scheduler = null;
                        }
                    }
                    if (scheduler == null) {
                        scheduler = lookupScheduledExecutor(
                                properties.getManagedScheduledExecutorJndi());
                    }
                    if (scheduler != null) {
                        registrar.setScheduler(scheduler);
                    }
                }
            };
        }

        @Bean(destroyMethod = "close")
        RegistrySubscription dynamicThreadPoolRegistrySubscription(
                DynamicThreadPoolService service,
                IRegistry registry,
                ThreadPoolConfigAdjustListener listener) {
            RegistrySubscription subscription = registry.subscribe(
                    service.getApplicationName(), listener::onMessage);
            LOGGER.info("dynamic thread pool registry subscription initialized: app={}",
                    service.getApplicationName());
            return subscription;
        }
    }
}
